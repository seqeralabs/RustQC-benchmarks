package checks

/**
 * RSeQC geneBody_coverage.py 5.0.4. RustQC profiles one transcript per gene from the GTF, so the
 * upstream run gets a BED12 of those same transcripts (bin/gtf_representative_bed.py,
 * GTF_REPRESENTATIVE_BED) and the coverage table must be identical.
 */
class GeneBodyCoverage extends ToolCheck {

    String getName() { 'gene_body_coverage' }

    List<String> getOutputs() { ['rseqc/gene_body_coverage/{sample}.geneBodyCoverage.txt'] }

    Map<String, String> getReferences() {
        ['rseqc/gene_body_coverage/geneBodyCoverage.txt': 'rseqc/gene_body_coverage/{sample}.geneBodyCoverage.txt']
    }

    // geneBody_coverage.py labels its row with the name of the BAM file, RustQC with the sample
    // name, so the label (first column) is left out; the header and all 100 values must be identical.
    void crosscheck(Run run) {
        def actual = withoutLabel(run.lines(run.output(outputs[0])))
        def expected = withoutLabel(run.referenceLines('rseqc/gene_body_coverage/geneBodyCoverage.txt'))
        assert actual == expected : "geneBodyCoverage.txt differs from geneBody_coverage.py:\n" +
            "  RustQC:   ${actual}\n  upstream: ${expected}"
    }

    private static List<String> withoutLabel(List<String> lines) {
        return lines.findAll { it.trim() }.collect { line -> line.split('\t', -1).drop(1).join('\t') }
    }

    // The two table rows: the percentile header and the coverage row
    Object regressionView(Run run) {
        return run.lines(run.output(outputs[0]))
    }
}
