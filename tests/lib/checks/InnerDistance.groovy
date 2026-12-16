package checks

/** RSeQC inner_distance.py. The crosscheck of tests/rna/rustqc/inner_distance.nf.test, as a check of the matrix and full-size runs. */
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
        if (run.ds?.set == 'fullsize') {
            fullsizeDistanceMatch(run)
        } else {
            run.assertIdentical(outputs[0], 'rseqc/inner_distance/inner_distance.txt', 'inner_distance.txt')
        }
        run.assertIdentical(outputs[1], 'rseqc/inner_distance/inner_distance_freq.txt', 'inner_distance_freq.txt')
    }

    /**
     * Full-size only: byte-identical except two read pairs of the HCC1395 run (Ensembl 111 GTF).
     * RSeQC (SAM.py:3577-3583) never adds the first BED transcript of each chromosome to its
     * Intersecter. RustQC reproduces that drop (inner_distance.rs:194), but its "first" is the first
     * transcript in GTF order (chr1: ENST00000624431), RSeQC's the first in the position-sorted BED
     * (ENST00000456328). So these pairs are `sameTranscript=No,dist=genomic` in RustQC and
     * `sameTranscript=Yes` in RSeQC. Nothing else is tolerated: the read names, the order, and every
     * other line must be identical.
     */
    static final Set<String> FIRST_TRANSCRIPT_PAIRS = ['HCC1395__SRR892423.30692892', 'HCC1395__SRR892423.140965428'] as Set

    private void fullsizeDistanceMatch(Run run) {
        def out = run.output(outputs[0])
        def ref = run.reference('rseqc/inner_distance/inner_distance.txt')
        assert out.isFile() : "Missing RustQC output: ${out}"
        assert ref.isFile() : "Missing upstream reference: ${ref}"
        def actual   = run.lines(out)
        def expected = run.referenceLines('rseqc/inner_distance/inner_distance.txt')
        assert actual.size() == expected.size() : "inner_distance.txt: ${actual.size()} lines, upstream ${expected.size()}"
        def differing = []
        actual.eachWithIndex { line, i ->
            if (line == expected[i]) return
            def a = line.split('\t', -1)
            def e = expected[i].split('\t', -1)
            boolean known = a.length == 3 && e.length == 3 && a[0] == e[0] && a[0] in FIRST_TRANSCRIPT_PAIRS &&
                a[2] == 'sameTranscript=No,dist=genomic' && e[2].startsWith('sameTranscript=Yes')
            if (!known) differing << "Line ${i}:\n    actual:   '${line}'\n    expected: '${expected[i]}'"
        }
        assert differing.isEmpty() : "inner_distance.txt differs from upstream beyond the known first-transcript pairs:\n" +
            differing.take(20).join('\n')
    }

    Object regressionView(Run run) {
        return outputs.collectEntries { rel ->
            def lines = run.lines(run.output(rel))
            [(rel.contains('_freq') ? 'freq' : 'distance'): [md5: Run.md5(lines), rows: lines.size()]]
        }
    }
}
