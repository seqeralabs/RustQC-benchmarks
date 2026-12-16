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
        run.assertIdentical(outputs[0], 'rseqc/tin/{sample}.summary.txt', 'TIN summary')
        def actual   = Run.sortRows(run.lines(run.output(outputs[1])))
        def expected = Run.sortRows(run.referenceLines('rseqc/tin/{sample}.tin.xls'))
        if (actual != expected) {
            CompareUtils.textMatch(actual, expected, [])
            assert false : 'TIN xls differs from upstream (whitespace or line endings only)'
        }
    }

    Object regressionView(Run run) {
        return outputs.collectEntries { rel ->
            def lines = run.lines(run.output(rel))
            [(rel.tokenize('.')[-1]): [md5: Run.md5(lines), rows: lines.size()]]
        }
    }
}
