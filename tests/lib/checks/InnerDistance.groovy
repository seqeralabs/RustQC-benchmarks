package checks

/** RSeQC inner_distance.py. The crosscheck of tests/rna/rustqc/inner_distance.nf.test, as a matrix check (single-end datasets: `expect: absent`). */
class InnerDistance extends ToolCheck {

    String getName() { 'inner_distance' }

    List<String> getOutputs() {
        ['rseqc/inner_distance/{sample}.inner_distance.txt', 'rseqc/inner_distance/{sample}.inner_distance_freq.txt']
    }

    Map<String, String> getReferences() {
        [
            'rseqc/inner_distance/inner_distance.txt'     : 'rseqc/inner_distance/txt/{sample}.inner_distance.txt',
            'rseqc/inner_distance/inner_distance_freq.txt': 'rseqc/inner_distance/txt/{sample}.inner_distance_freq.txt',
        ]
    }

    // As inner_distance.nf.test: byte-identical, per-read classification and row order included.
    // Both tools sample the first 1,000,000 pairs (RSeQC -k and RustQC --inner-distance-sample-size
    // have the same default)
    void crosscheck(Run run) {
        run.assertIdentical(outputs[0], 'rseqc/inner_distance/inner_distance.txt', 'inner_distance.txt')
        run.assertIdentical(outputs[1], 'rseqc/inner_distance/inner_distance_freq.txt', 'inner_distance_freq.txt')
    }

    Object regressionView(Run run) {
        return outputs.collectEntries { rel ->
            def lines = run.lines(run.output(rel))
            [(rel.contains('_freq') ? 'freq' : 'distance'): [md5: Run.md5(lines), rows: lines.size()]]
        }
    }
}
