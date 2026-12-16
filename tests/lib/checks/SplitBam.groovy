package checks

/**
 * RSeQC split_bam.py 5.0.4: the record counts (stdout of split_bam.py, `<sample>.split_bam.txt`)
 * on the region BED the pipeline makes from the GTF (SPLIT_BAM_REGIONS), which both RustQC and
 * split_bam.py are given. The BED travels with the reference, as `split_bam_regions.bed`.
 *
 * The split BAMs themselves are checked by tests/rna/rustqc/split_bam.nf.test.
 */
class SplitBam extends ToolCheck {

    String getName() { 'split_bam' }

    List<String> getOutputs() { ['rseqc/split_bam/{sample}.split_bam.txt'] }

    Map<String, String> getReferences() {
        [
            'rseqc/split_bam/split_bam.txt'        : 'rseqc/split_bam/{sample}.split_bam.txt',
            'rseqc/split_bam/split_bam_regions.bed': 'rseqc/split_bam/split_bam_regions.bed',
        ]
    }

    void crosscheck(Run run) {
        run.assertIdentical(outputs[0], 'rseqc/split_bam/split_bam.txt', 'split_bam.txt')
    }

    Object regressionView(Run run) {
        return run.lines(run.output(outputs[0]))
    }
}
