package checks

/** preseq lc_extrap. The crosscheck of tests/rna/rustqc/preseq.nf.test, as a matrix check. */
class Preseq extends ToolCheck {

    String getName() { 'preseq' }

    List<String> getOutputs() { ['preseq/{sample}.lc_extrap.txt'] }

    Map<String, String> getReferences() {
        ['preseq/{sample}.lc_extrap.txt': 'preseq/{sample}.lc_extrap.txt']
    }

    // As preseq.nf.test: RustQC draws the same std::mt19937 + std::binomial_distribution stream as
    // upstream preseq with the same seed (408, conf/modules.config), so the output is byte-identical
    // on Linux (the full-size run is Linux only; libc++ on macOS draws a different stream).
    // A dataset may set `tolerances.preseq_rel` in tests/datasets.yml (its reason is given there):
    // lc_extrap.txt is then compared as numbers, with the same rows and the same TOTAL_READS column
    // exactly, and the other columns within that relative tolerance.
    void crosscheck(Run run) {
        Double tol = run.ds.tolerance('preseq_rel')
        if (tol == null) {
            run.assertIdentical(outputs[0], 'preseq/{sample}.lc_extrap.txt', 'lc_extrap.txt')
            return
        }
        def actual   = run.lines(run.output(outputs[0]))
        def expected = run.referenceLines('preseq/{sample}.lc_extrap.txt')
        assert actual.size() == expected.size() : "lc_extrap.txt: ${actual.size()} lines, upstream ${expected.size()}"
        assert actual[0] == expected[0] : "lc_extrap.txt header: '${actual[0]}' vs upstream '${expected[0]}'"
        double maxRel = 0
        [actual.drop(1), expected.drop(1)].transpose().eachWithIndex { pair, i ->
            def a = pair[0].split('\t', -1)
            def e = pair[1].split('\t', -1)
            assert a.length == e.length : "lc_extrap.txt row ${i + 1}: ${a.length} columns, upstream ${e.length}"
            assert a[0] == e[0] : "lc_extrap.txt row ${i + 1}: TOTAL_READS ${a[0]} vs upstream ${e[0]}"
            (1..<a.length).each { c ->
                if (a[c] == e[c]) return
                double x = a[c].toDouble(), y = e[c].toDouble()
                double rel = Math.abs(x - y) / Math.max(Math.abs(x), Math.abs(y))
                assert rel <= tol : "lc_extrap.txt row ${i + 1} column ${c + 1}: ${a[c]} vs upstream ${e[c]} (relative difference ${rel} > ${tol})"
                maxRel = Math.max(maxRel, rel)
            }
        }
        println "preseq lc_extrap.txt: within tolerance ${tol} of upstream, max relative difference ${maxRel}"
    }

    Object regressionView(Run run) {
        def lines = run.lines(run.output(outputs[0]))
        return [md5: Run.md5(lines), rows: lines.size()]
    }
}
