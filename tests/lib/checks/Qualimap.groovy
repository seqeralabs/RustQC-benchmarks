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
            run.assertIdentical(rel, rel, "coverage_profile_along_genes_(${tier}).txt")
        }
        def results = { List<String> lines -> ExactCompare.qualimapMotifTiesAsSets('rnaseq_qc_results.txt', lines) }
        ExactCompare.exactMatch(
            results(run.output(outputs[0]).readLines()),
            results(run.referenceLines('qualimap/rnaseq_qc_results.txt')),
            ['    bam file = ', '    gff file = ']
        )
    }

    Object regressionView(Run run) {
        return outputs.collectEntries { rel ->
            def lines = run.output(rel).readLines().findAll { !it.startsWith('#') }
            [(rel.tokenize('/').last()): [md5: Run.md5(lines), rows: lines.size()]]
        }
    }
}
