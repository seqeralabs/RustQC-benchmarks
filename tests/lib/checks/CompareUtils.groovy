/**
 * Shared comparison utilities for RustQC benchmark nf-tests.
 *
 * Provides methods for comparing RustQC outputs against upstream tool
 * reference snapshots with configurable tolerance and filtering.
 *
 * Lives in the `checks` package so the per-tool checks in this directory can use it
 * (a packaged Groovy class cannot reference a class in the default package).
 * tests/lib/CompareUtils.groovy re-exports it under its old, unqualified name.
 */
package checks

class CompareUtils {

    /**
     * Compare two TSV/tabular files line-by-line with configurable rules.
     *
     * @param actual    Lines from the RustQC output file
     * @param expected  Lines from the upstream reference snapshot
     * @param opts      Map with optional keys:
     *   - tolerance     (double):        absolute numeric tolerance (default: 0.0 = exact)
     *   - relTolerance  (double):        relative numeric tolerance (default: 0.0 = unused)
     *                                    When both tolerance and relTolerance are set, a value
     *                                    passes if it satisfies EITHER check (lenient mode).
     *   - skipPrefixes  (List<String>):  skip lines starting with these prefixes
     *   - skipColumns   (Set<Integer>):  column indices to ignore in comparison
     *   - trimLines     (boolean):       trim whitespace from lines (default: true)
     *   - delimiter     (String):        column delimiter (default: '\t')
     *   - skipBlank     (boolean):       skip blank lines (default: true)
     *   - maxErrors     (int):           max mismatches to report (default: 20)
     *
     * @throws AssertionError with detailed mismatch report
     */
    static void tsvMatch(List<String> actual, List<String> expected, Map opts = [:]) {
        double tolerance    = opts.tolerance    ?: 0.0
        double relTolerance = opts.relTolerance ?: 0.0
        List<String> skipPrefixes = opts.skipPrefixes ?: []
        Set<Integer> skipColumns  = (opts.skipColumns ?: []) as Set
        boolean trimLines = opts.containsKey('trimLines') ? opts.trimLines : true
        String delimiter  = opts.delimiter ?: '\t'
        boolean skipBlank = opts.containsKey('skipBlank') ? opts.skipBlank : true
        int maxErrors     = opts.maxErrors ?: 20

        // Pre-process lines
        actual   = prepareLines(actual, skipPrefixes, trimLines, skipBlank)
        expected = prepareLines(expected, skipPrefixes, trimLines, skipBlank)

        assert actual.size() == expected.size() :
            "Line count mismatch: actual=${actual.size()}, expected=${expected.size()}\n" +
            "First divergence around line ${Math.min(actual.size(), expected.size())}"

        List<String> errors = []

        actual.eachWithIndex { line, i ->
            def aCols = line.split(delimiter, -1)
            def eCols = expected[i].split(delimiter, -1)

            if (aCols.length != eCols.length) {
                errors << "Line ${i}: column count ${aCols.length} vs ${eCols.length}"
                return
            }

            aCols.eachWithIndex { val, j ->
                if (j in skipColumns) return

                // Try numeric comparison if tolerance is set
                if (tolerance > 0 || relTolerance > 0) {
                    try {
                        // Treat NA/NaN as 0 for numeric comparison (common in R output)
                        def aStr = val.trim().toUpperCase()
                        def eStr = eCols[j].trim().toUpperCase()
                        double aNum = (aStr == 'NA' || aStr == 'NAN') ? 0.0 : val.toDouble()
                        double eNum = (eStr == 'NA' || eStr == 'NAN') ? 0.0 : eCols[j].toDouble()

                        // Exact match — always pass (handles 0.0 vs 0.0 edge case)
                        if (aNum == eNum) return

                        boolean withinAbsolute = (tolerance > 0) ? Math.abs(aNum - eNum) <= tolerance : false
                        boolean withinRelative = false
                        if (relTolerance > 0 && eNum != 0.0) {
                            withinRelative = Math.abs((aNum - eNum) / eNum) <= relTolerance
                        }

                        // Pass if EITHER tolerance is satisfied (lenient when both set)
                        if (!withinAbsolute && !withinRelative) {
                            def details = []
                            if (tolerance > 0) details << "abs diff ${Math.abs(aNum - eNum)}, tolerance ${tolerance}"
                            if (relTolerance > 0 && eNum != 0.0) details << "rel diff ${Math.abs((aNum - eNum) / eNum)}, tolerance ${relTolerance}"
                            errors << "Line ${i}, col ${j}: ${aNum} vs ${eNum} (${details.join('; ')})"
                        }
                        return
                    } catch (NumberFormatException e) {
                        // Fall through to string comparison
                    }
                }

                // String comparison
                if (val != eCols[j]) {
                    errors << "Line ${i}, col ${j}: '${val}' vs '${eCols[j]}'"
                }
            }
        }

        if (errors) {
            int shown = Math.min(errors.size(), maxErrors)
            String report = "TSV comparison failed with ${errors.size()} mismatches"
            if (errors.size() > maxErrors) {
                report += " (showing first ${maxErrors})"
            }
            report += ":\n" + errors.take(maxErrors).collect { "  - ${it}" }.join('\n')
            assert false : report
        }
    }

    /**
     * Compare text reports line-by-line, ignoring header/log lines.
     *
     * @param actual          Lines from the RustQC output
     * @param expected        Lines from the upstream reference
     * @param ignorePrefixes  Line prefixes to filter out (e.g. ['Load BAM', 'processing'])
     *
     * @throws AssertionError with line-by-line diff
     */
    static void textMatch(List<String> actual, List<String> expected,
                          List<String> ignorePrefixes = []) {
        actual   = prepareLines(actual, ignorePrefixes, true, true)
        expected = prepareLines(expected, ignorePrefixes, true, true)

        assert actual.size() == expected.size() :
            "Line count mismatch: actual=${actual.size()}, expected=${expected.size()}"

        List<String> errors = []
        actual.eachWithIndex { line, i ->
            if (line != expected[i]) {
                errors << "Line ${i}:\n    actual:   '${line}'\n    expected: '${expected[i]}'"
            }
        }

        if (errors) {
            int shown = Math.min(errors.size(), 20)
            assert false : "Text comparison failed with ${errors.size()} mismatches:\n" +
                errors.take(20).join('\n')
        }
    }

    /**
     * Assert a file exists and has at least the given size in bytes.
     * Useful for checking plot files (PNG/PDF/SVG) without comparing content.
     */
    static void fileMinSize(java.nio.file.Path file, long minBytes) {
        assert java.nio.file.Files.exists(file) :
            "File not found: ${file}"
        long size = java.nio.file.Files.size(file)
        assert size >= minBytes :
            "File ${file.fileName} too small: ${size} bytes (minimum: ${minBytes})"
    }

    /**
     * Extract a range of lines from a file, useful for comparing
     * specific sections (e.g. data rows, skipping headers).
     */
    static List<String> extractLines(java.nio.file.Path file, int from, int to) {
        def lines = file.readLines()
        int end = Math.min(to, lines.size())
        return (from < end) ? lines.subList(from, end) : []
    }

    // ── bigWig / bedGraph helpers ─────────────────────────────────────

    /** Decodes bigWig files when no host `bigWigToBedGraph` is on the PATH. */
    static final String BIGWIGTOBEDGRAPH_IMAGE =
        'quay.io/biocontainers/ucsc-bigwigtobedgraph:469--h664eb37_1'

    /**
     * Decode a bigWig file to bedGraph lines (chrom, start, end, value).
     *
     * bigWig bytes differ between writers, so tests compare the decoded intervals.
     * Uses the host `bigWigToBedGraph` if present, else runs it in BIGWIGTOBEDGRAPH_IMAGE
     * from the nf-test `then` block (not inside a Nextflow process).
     */
    static List<String> bedGraphFromBigWig(java.nio.file.Path bigWig) {
        def bw = bigWig.toAbsolutePath()
        assert java.nio.file.Files.exists(bw) : "bigWig not found: ${bw}"

        // The full-size comparison (FULLSIZE_COMPARE runs in an image without the UCSC tools) is given the
        // tracks already decoded by BIGWIG_TO_BEDGRAPH (same tool, `bigWigToBedGraph <bw> stdout`): <dir>/<bigWig name>.bedGraph
        def decoded = System.getenv('RUSTQC_BIGWIG_BEDGRAPH_DIR')
        if (decoded) {
            def f = new java.io.File(decoded, "${bw.fileName}.bedGraph")
            assert f.isFile() : "No decoded bedGraph ${f} for ${bw.fileName} (BIGWIG_TO_BEDGRAPH)"
            return f.readLines()
        }

        // Write to stdout so the Docker fallback only needs the input directory mounted
        List<String> cmd = hasCommand('bigWigToBedGraph')
            ? ['bigWigToBedGraph', bw, 'stdout']
            : ['docker', 'run', '--rm', '-v', "${bw.parent}:${bw.parent}:ro",
               BIGWIGTOBEDGRAPH_IMAGE, 'bigWigToBedGraph', bw, 'stdout']

        def proc = new ProcessBuilder(cmd.collect { it.toString() }).start()
        def stderr = new StringBuilder()
        proc.consumeProcessErrorStream(stderr)
        def lines = proc.inputStream.readLines()
        proc.waitFor()
        assert proc.exitValue() == 0 :
            "Command failed (exit ${proc.exitValue()}): ${cmd.join(' ')}\n${stderr}"
        return lines
    }

    /** Exact comparison of two bedGraph interval lists (chrom, start, end, value). */
    static void bedGraphMatch(List<String> actual, List<String> expected) {
        tsvMatch(actual, expected, [tolerance: 0.0])
    }

    /** MD5 of `lines` joined with newlines plus a trailing one, i.e. `md5sum` of the file. */
    static String md5BedGraphLines(List<String> lines) {
        def digest = java.security.MessageDigest.getInstance('MD5')
        byte[] hash = digest.digest((lines.join('\n') + '\n').getBytes('UTF-8'))
        return hash.collect { String.format('%02x', it) }.join('')
    }

    // ── Internal helpers ──────────────────────────────────────────────

    private static boolean hasCommand(String cmd) {
        System.getenv('PATH').split(java.io.File.pathSeparator).any { dir ->
            java.nio.file.Files.isExecutable(java.nio.file.Paths.get(dir, cmd))
        }
    }

    /**
     * Filter and clean lines: remove blank lines, trim whitespace,
     * remove lines matching any of the given prefixes.
     */
    private static List<String> prepareLines(List<String> lines,
                                              List<String> skipPrefixes,
                                              boolean trim,
                                              boolean skipBlank) {
        def result = lines
        if (trim) {
            result = result.collect { it.trim() }
        }
        if (skipBlank) {
            result = result.findAll { it != '' }
        }
        if (skipPrefixes) {
            result = result.findAll { line ->
                !skipPrefixes.any { prefix -> line.startsWith(prefix) }
            }
        }
        return result
    }

    /**
     * Tool versions from versions.yml, with RustQC's own version checked and then masked.
     *
     * RustQC comes from the moving :dev image, so its exact version changes at every release
     * (and post-release bump, seqeralabs/RustQC#294) without anything else changing. It must
     * still be there and look like a version (1.0.0, 1.0.1-dev); every other tool's version is
     * kept as it is, so the snapshot still catches a tool changing version.
     */
    static Map withRustqcVersionChecked(Map versions) {
        String rustqc = versions?.RUSTQC_RNA?.rustqc?.toString()
        assert rustqc ==~ /\d+\.\d+\.\d+(-[0-9A-Za-z.-]+)?/ : "RustQC version in versions.yml is '${rustqc}'"
        return versions.collectEntries { process, tools ->
            [(process): process == 'RUSTQC_RNA'
                ? tools.collectEntries { tool, version -> [(tool): tool == 'rustqc' ? '<checked>' : version] }
                : tools]
        }
    }
}
