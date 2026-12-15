package checks

/** RSeQC tin.py. The crosscheck of tests/rna/rustqc/tin.nf.test, as a check of the full-size run. */
class Tin extends ToolCheck {

    String getName() { 'tin' }

    List<String> getOutputs() { ['rseqc/tin/{sample}.summary.txt', 'rseqc/tin/{sample}.tin.xls'] }

    Map<String, String> getReferences() {
        [
            'rseqc/tin/summary.txt': 'rseqc/tin/{sample}.summary.txt',
            'rseqc/tin/tin.xls'    : 'rseqc/tin/{sample}.tin.xls',
        ]
    }

    // As tin.nf.test: RustQC reproduces tin.py byte for byte (values, row order and summary)
    void crosscheck(Run run) {
        run.assertIdentical(outputs[0], 'rseqc/tin/summary.txt', 'TIN summary')
        run.assertIdentical(outputs[1], 'rseqc/tin/tin.xls', 'TIN xls')
    }

    Object regressionView(Run run) {
        return outputs.collectEntries { rel ->
            def lines = run.lines(run.output(rel))
            [(rel.tokenize('.')[-1]): [md5: Run.md5(lines), rows: lines.size()]]
        }
    }
}
