package checks

/** Qualimap rnaseq. The crosscheck of tests/rna/rustqc/qualimap.nf.test, as a check of the full-size run. */
class Qualimap extends ToolCheck {

    static final List<String> TIERS = ['total', 'high', 'low']

    String getName() { 'qualimap' }

    List<String> getOutputs() {
        ['qualimap/rnaseq_qc_results.txt'] + TIERS.collect { "qualimap/raw_data_qualimapReport/coverage_profile_along_genes_(${it}).txt".toString() }
    }

    // Qualimap's published directory is named after the sample (QUALIMAP_RNASEQ's prefix)
    Map<String, String> getReferences() {
        Map<String, String> refs = ['qualimap/rnaseq_qc_results.txt': 'qualimap/{sample}/rnaseq_qc_results.txt']
        TIERS.each { tier ->
            def name = "qualimap/raw_data_qualimapReport/coverage_profile_along_genes_(${tier}).txt".toString()
            refs[name] = name.replace('qualimap/', 'qualimap/{sample}/')
        }
        return refs
    }

    // Same semantics as qualimap.nf.test: the three gene body coverage profiles byte-identical;
    // rnaseq_qc_results.txt identical except "bam file =" / "gff file =" (they name the inputs) and
    // the order of junction motifs with equal percentages (Java HashMap order: tied runs as sets)
    void crosscheck(Run run) {
        TIERS.eachWithIndex { tier, i ->
            def rel = outputs[i + 1]
            def what = "coverage_profile_along_genes_(${tier}).txt"
            if (run.ds.accepts('qualimap.coverage_profile_number_format')) {
                sameValues(run.lines(run.output(rel)), run.referenceLines(rel), what)
            } else {
                run.assertIdentical(rel, rel, what)
            }
        }
        // Accepted difference `qualimap.infinite_bias_symbol`: an infinite bias (a 5' or 3' bias of 0 in the
        // ratio) is `inf` in RustQC (src/rna/qualimap/format.rs, `v.to_string()`), `∞` in Qualimap's Java
        boolean infinity = run.ds.accepts('qualimap.infinite_bias_symbol')
        def results = { List<String> lines ->
            def l = infinity ? lines.collect { it.replaceAll(/^(\s+.*bias = )-?inf$/) { all, head -> all.contains('-inf') ? head + '-∞' : head + '∞' } } : lines
            ExactCompare.qualimapMotifTiesAsSets('rnaseq_qc_results.txt', l)
        }
        ExactCompare.exactMatch(
            results(run.output(outputs[0]).readLines()),
            results(run.referenceLines('qualimap/rnaseq_qc_results.txt')),
            ['    bam file = ', '    gff file = ']
        )
    }

    /**
     * Accepted difference `qualimap.coverage_profile_number_format` (tests/datasets.yml): the same rows
     * with the same values, whatever the number format. RustQC prints a value below 1e-3 in decimal
     * (0.000970873786407767), Java's Double.toString in E notation (9.70873786407767E-4); until
     * RustQC prints Java's format, a dataset can accept it for the coverage profiles only.
     */
    static void sameValues(List<String> actual, List<String> expected, String what) {
        assert actual.size() == expected.size() : "${what}: ${actual.size()} lines, upstream ${expected.size()}"
        actual.indices.each { i ->
            def a = actual[i].split('\t', -1), e = expected[i].split('\t', -1)
            assert a.length == e.length : "${what} line ${i + 1}: ${actual[i]} vs ${expected[i]}"
            a.indices.each { j ->
                if (a[j] == e[j]) return
                def x = a[j].isDouble() ? a[j].toDouble() : null, y = e[j].isDouble() ? e[j].toDouble() : null
                assert x != null && x == y : "${what} line ${i + 1}, column ${j + 1}: '${a[j]}' vs upstream '${e[j]}'"
            }
        }
    }

    Object regressionView(Run run) {
        return outputs.collectEntries { rel ->
            def lines = run.output(rel).readLines().findAll { !it.startsWith('#') }
            [(rel.tokenize('/').last()): [md5: Run.md5(lines), rows: lines.size()]]
        }
    }
}
