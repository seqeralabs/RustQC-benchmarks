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
    // name, so the label (first column) is left out; the header and all 100 values must be equal.
    // Values are compared as numbers: geneBody_coverage.py prints a bin as an int (659) when every
    // transcript had a pileup column there and as a float (659.0) otherwise, RustQC always as a
    // float (RustQC #279).
    void crosscheck(Run run) {
        def actual = withoutLabel(run.lines(run.output(outputs[0])))
        def expected = withoutLabel(run.referenceLines('rseqc/gene_body_coverage/geneBodyCoverage.txt'))
        assert sameValues(actual, expected) : "geneBodyCoverage.txt differs from geneBody_coverage.py:\n" +
            "  RustQC:   ${actual}\n  upstream: ${expected}"
    }

    private static List<List<String>> withoutLabel(List<String> lines) {
        return lines.findAll { it.trim() }.collect { line -> line.split('\t', -1).drop(1) as List<String> }
    }

    // Same rows and cells; numeric cells equal as numbers (so 659 == 659.0, but 659 != 659.5)
    private static boolean sameValues(List<List<String>> a, List<List<String>> b) {
        if (a.size() != b.size()) return false
        for (int i = 0; i < a.size(); i++) {
            if (a[i].size() != b[i].size()) return false
            for (int j = 0; j < a[i].size(); j++) {
                if (a[i][j] != b[i][j] && !sameNumber(a[i][j], b[i][j])) return false
            }
        }
        return true
    }

    private static boolean sameNumber(String x, String y) {
        try {
            return new BigDecimal(x.trim()).compareTo(new BigDecimal(y.trim())) == 0
        } catch (NumberFormatException ignored) {
            return false
        }
    }

    // The two table rows: the percentile header and the coverage row
    Object regressionView(Run run) {
        return run.lines(run.output(outputs[0]))
    }
}
