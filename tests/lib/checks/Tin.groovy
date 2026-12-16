package checks

/** RSeQC tin.py. The crosscheck of tests/rna/rustqc/tin.nf.test, as a matrix check (the reference file names carry the sample name, as in snapshots/rna/small). */
class Tin extends ToolCheck {

    String getName() { 'tin' }

    List<String> getOutputs() { ['rseqc/tin/{sample}.summary.txt', 'rseqc/tin/{sample}.tin.xls'] }

    Map<String, String> getReferences() {
        [
            'rseqc/tin/{sample}.summary.txt': 'rseqc/tin/{sample}.summary.txt',
            'rseqc/tin/{sample}.tin.xls'    : 'rseqc/tin/{sample}.tin.xls',
        ]
    }

    // The summary is compared byte for byte, as in tin.nf.test. The xls is compared with its rows
    // sorted: the row order of the upstream tin.xls is the iteration order of a Perl hash in the
    // harness's gtf2bed (unstable between runs), which RustQC cannot and should not reproduce on a
    // real annotation (adjacent transcripts with equal TIN swap). Every row, and so every value, must
    // still be identical.
    void crosscheck(Run run) {
        Double tol = run.ds.tolerance('tin_rel')
        if (tol == null) {
            run.assertIdentical(outputs[0], 'rseqc/tin/{sample}.summary.txt', 'TIN summary')
        } else {
            summaryWithin(run.lines(run.output(outputs[0])), run.referenceLines('rseqc/tin/{sample}.summary.txt'), tol)
        }
        def actual   = Run.sortRows(run.lines(run.output(outputs[1])))
        def expected = Run.sortRows(run.referenceLines('rseqc/tin/{sample}.tin.xls'))
        if (actual != expected) {
            CompareUtils.textMatch(actual, expected, [])
            assert false : 'TIN xls differs from upstream (whitespace or line endings only)'
        }
    }

    /**
     * The summary row with its three numbers (mean, median, stdev) within a relative tolerance: tin.py
     * writes numpy.mean / median / std of the transcripts' TINs (tin.py line 318), and numpy.mean sums
     * pairwise, so the last bit of the mean can differ from RustQC's sum. The BAM name column and the
     * header are exact.
     */
    static void summaryWithin(List<String> actual, List<String> expected, double tol) {
        assert actual.size() == expected.size() : "TIN summary: ${actual.size()} lines, upstream ${expected.size()}"
        assert actual[0] == expected[0] : "TIN summary header: '${actual[0]}' vs upstream '${expected[0]}'"
        [actual.drop(1), expected.drop(1)].transpose().each { pair ->
            def a = pair[0].split('\t', -1), e = pair[1].split('\t', -1)
            assert a.length == e.length && a[0] == e[0] : "TIN summary row: '${pair[0]}' vs upstream '${pair[1]}'"
            (1..<a.length).each { c ->
                if (a[c] == e[c]) return
                double x = a[c].toDouble(), y = e[c].toDouble()
                double rel = Math.abs(x - y) / Math.max(Math.abs(x), Math.abs(y))
                assert rel <= tol : "TIN summary column ${c + 1}: ${a[c]} vs upstream ${e[c]} (relative difference ${rel} > ${tol})"
                println "TIN summary column ${c + 1}: ${a[c]} vs upstream ${e[c]}, relative difference ${rel} (tolerance ${tol})"
            }
        }
    }

    Object regressionView(Run run) {
        return outputs.collectEntries { rel ->
            def lines = run.lines(run.output(rel))
            [(rel.tokenize('.')[-1]): [md5: Run.md5(lines), rows: lines.size()]]
        }
    }
}
