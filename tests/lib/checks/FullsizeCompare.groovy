/**
 * The comparison step of the full-size run (modules/local/fullsize_compare.nf): RustQC's
 * outputs against the upstream tools' on the same BAM, with the checks library of the nf-test
 * suites (Checks), and a report instead of a failed test.
 *
 *     groovy -cp tests/lib tests/lib/checks/FullsizeCompare.groovy \
 *         <dataset id> <rustqc dir> <dir with the upstream outputs> <report dir>
 *
 * The upstream outputs are given as plain files in one directory (their names are unique);
 * they are laid out as the pipeline publishes them, and checks.Refgen copies them into the
 * dataset's references.dir, exactly as `refgen` does for the committed references. Run it in
 * a directory that holds tests/datasets.yml (the dataset's references.dir is resolved there).
 *
 * Writes <report dir>/comparison.md, comparison.json and, per failing tool, <tool>.txt with the
 * differences (or the inconsistency of an invalid upstream reference); <report dir>/status.txt is
 * PASS, FAIL or UPSTREAM_INVALID. Exits 0 in all cases (the pipeline decides what they mean), 1 only if the comparison itself cannot run.
 */
package checks

import groovy.json.JsonOutput

class FullsizeCompare {

    static void main(String[] args) {
        assert args.length in [4, 6] : 'usage: FullsizeCompare <dataset id> <rustqc dir> <upstream dir> <report dir> [<tool_versions.txt> <RustQC image>]'
        def (String id, String rustqc, String upstream, String report) = args as List
        File versions = args.length == 6 ? new File(args[4]) : null
        String image  = args.length == 6 ? args[5] : ''
        System.exit(run(id, new File(rustqc), new File(upstream), new File(report), versions, image))
    }

    static int run(String id, File rustqcDir, File upstreamDir, File reportDir, File versionsFile = null, String image = '') {
        reportDir.mkdirs()
        def ds = datasets.Datasets.get(id)
        assert rustqcDir.isDirectory() : "No RustQC output directory ${rustqcDir}"

        // Lay the flat upstream files out as the pipeline publishes them (the `references` of
        // each tool: reference name -> published path)
        File layout = new File(reportDir.absoluteFile.parentFile, 'upstream-layout')
        Checks.toolsFor(ds).each { ToolCheck check ->
            check.references.each { ref, src ->
                def found = findUpstream(upstreamDir, src.replace('{sample}', ds.sample as String))
                if (found == null) return
                def link = new File(layout, src.replace('{sample}', ds.sample as String))
                link.parentFile.mkdirs()
                java.nio.file.Files.createSymbolicLink(link.toPath(), found.toPath().toAbsolutePath())
            }
        }
        def missing = Refgen.export(ds, layout)

        Map<String, Map> tools = Checks.crosscheckReport(ds, rustqcDir)
        missing.each { tool ->
            // a `regression` tool has no upstream comparison (e.g. a skipped upstream tool): only `match` needs it
            if (tools[tool]?.status == 'pass' && ds.expectFor(tool) == 'match') tools[tool] = [expect: tools[tool].expect, status: 'fail', message: "no upstream output to compare with"]
        }
        // FAIL: RustQC differs from a valid reference. UPSTREAM_INVALID: a reference is internally
        // inconsistent (the upstream run is broken, RustQC was not compared with it); not a RustQC failure.
        boolean failed  = tools.any { tool, r -> r.status == 'fail' }
        boolean invalid = tools.any { tool, r -> r.status == 'upstream_invalid' }

        // The tool versions that ran against the ones the RustQC docs claim
        List<List<String>> versionTable = versionsFile == null ? [] :
            ToolVersions.table(ToolVersions.read(versionsFile), ToolVersions.expected(new File('tests/expected_tool_versions.yml')))
        List<String> versionProblems = versionsFile == null ? [] : ToolVersions.problems(versionTable)
        boolean versionsBad = !versionProblems.isEmpty()

        String verdict  = failed ? 'FAIL' : invalid ? 'UPSTREAM_INVALID' : versionsBad ? 'VERSION_MISMATCH' : 'PASS'

        tools.each { tool, r ->
            if (r.status in ['fail', 'upstream_invalid']) new File(reportDir, "${tool}.txt").text = r.message + '\n'
        }
        new File(reportDir, 'status.txt').text = verdict + '\n'
        new File(reportDir, 'comparison.json').text = JsonOutput.prettyPrint(JsonOutput.toJson([
            dataset: ds.id,
            sample : ds.sample,
            status : verdict,
            rustqc_image: image,
            tools  : tools,
            versions: versionTable.collect { [process: it[0], tool: it[1], version: it[2], expected: it[3], status: it[4]] },
        ])) + '\n'

        def rows = tools.collect { tool, r ->
            "| ${tool} | ${r.expect} | ${resultCell(r)} |"
        }
        def md = ["# RustQC against the upstream tools: ${ds.id}", '',
            "Result: **${verdict == 'UPSTREAM_INVALID' ? 'UPSTREAM REFERENCE INVALID' : verdict}**  (sample `${ds.sample}`)", '',
            "RustQC image: `${image ?: 'not recorded'}`", '',
            "Tools compared: ${tools.count { k, r -> r.status == 'pass' }} of ${tools.size()} pass", '',
            '| Tool | Expectation | Result |', '| --- | --- | --- |'] + rows
        if (versionsFile != null) {
            md += ['', '## Tool versions', '',
                'Checked against the versions the RustQC documentation claims (tests/expected_tool_versions.yml).', '',
                '| Process | Tool | Version | Documented | |', '| --- | --- | --- | --- | --- |']
            versionTable.each { r -> md << "| ${r[0].tokenize(':')[-1]} | ${r[1]} | ${r[2]} | ${r[3]} | ${r[4]} |".toString() }
            versionProblems.each { md << "" ; md << "**Version problem:** ${it}".toString() }
        }
        tools.findAll { tool, r -> r.status in ['fail', 'upstream_invalid'] }.each { tool, r ->
            md += ['', "## ${tool}", '', '```', abbreviate(r.message as String), '```', '', "Full text: `${tool}.txt`"]
        }
        new File(reportDir, 'comparison.md').text = md.join('\n') + '\n'

        println md.join('\n')
        return 0
    }

    /** An upstream file by its path under the layout: the bare file name, else a path suffix (a staged directory, e.g. Qualimap's). */
    private static File findUpstream(File dir, String src) {
        def parts = src.tokenize('/')
        for (int i = parts.size() - 1; i >= 0; i--) {
            def f = new File(dir, parts[i..-1].join('/'))
            if (f.isFile()) return f
        }
        return null
    }

    private static String resultCell(Map r) {
        switch (r.status) {
            case 'pass':             return 'pass'
            case 'skipped':          return 'skipped (upstream_error)'
            case 'upstream_invalid': return "skipped (upstream reference invalid: ${oneLine(r.message as String)})"
            default:                 return '**FAIL**'
        }
    }

    // A table cell: one line, no pipes, a bounded length
    private static String oneLine(String text) {
        def t = text.replaceAll(/\s+/, ' ').replace('|', '/')
        return t.size() <= 200 ? t : t.take(200) + '...'
    }

    private static String abbreviate(String text, int maxLines = 40) {
        def lines = text.readLines()
        return lines.size() <= maxLines ? text : (lines.take(maxLines) + "... (${lines.size() - maxLines} more lines)").join('\n')
    }
}
