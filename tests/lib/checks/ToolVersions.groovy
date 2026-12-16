/**
 * The tool versions of a full-size run against the ones RustQC's documentation claims
 * (tests/expected_tool_versions.yml). The run writes every process's tools and versions to
 * pipeline_info/tool_versions.txt (tab-separated: process, tool, version, with a header line);
 * FullsizeCompare shows them in the report and fails the run when a compared upstream tool ran at
 * another version, or its version was not recorded.
 */
package checks

import groovy.yaml.YamlSlurper

class ToolVersions {

    /** [process, tool, version] rows of the versions file; empty when there is none. */
    static List<List<String>> read(File tsv) {
        if (tsv == null || !tsv.isFile()) return []
        return tsv.readLines().findAll { it.trim() && !it.startsWith('process\t') }
            .collect { it.split('\t', -1).toList() }.findAll { it.size() >= 3 }
    }

    /** tool -> documented version (the `upstream:` entries of the expected-versions file). */
    static Map<String, String> expected(File yml) {
        def doc = new YamlSlurper().parse(yml) as Map
        return (doc.upstream as Map).collectEntries { k, v -> [(k as String): v as String] }
    }

    /**
     * Rows for the report: [process, tool, version, expected, status] with status ok | MISMATCH |
     * unchecked, then one `missing` row per expected tool that no comparison process reported.
     * Only processes under RUSTQC_BENCHMARKS (the comparison) are checked.
     */
    static List<List<String>> table(List<List<String>> rows, Map<String, String> expected) {
        def out = []
        def seen = [] as Set
        rows.sort { a, b -> a[0] <=> b[0] ?: a[1] <=> b[1] }.each { row ->
            def (proc, tool, version) = row
            def want = expected[tool]
            boolean compared = proc.contains('RUSTQC_BENCHMARKS:') || proc.startsWith('RUSTQC_BENCHMARKS')
            if (want != null && compared) {
                seen << tool
                out << [proc, tool, version, want, version == want ? 'ok' : 'MISMATCH']
            } else {
                out << [proc, tool, version, '', 'unchecked']
            }
        }
        (expected.keySet() - seen).each { tool -> out << ['-', tool, '', expected[tool], 'missing'] }
        return out
    }

    static List<String> problems(List<List<String>> table) {
        table.findAll { it[4] in ['MISMATCH', 'missing'] }.collect { row ->
            row[4] == 'missing' ? "${row[1]} ${row[3]}: no version recorded" : "${row[0]}: ${row[1]} ${row[2]}, the docs claim ${row[3]}"
        }
    }
}
