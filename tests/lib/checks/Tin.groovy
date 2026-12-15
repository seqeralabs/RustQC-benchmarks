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

    // As tin.nf.test (summary byte for byte; the xls too, values and row order), except that the
    // order among transcripts with identical coordinates (chrom, tx_start, tx_end) is ignored: tin.py
    // leaves it unspecified, and it is what differs between the tools on e.g. the 40 kb smoke genome
    // (equal TIN 0.0, swapped rows). The order of the coordinate groups and every value are still compared.
    void crosscheck(Run run) {
        run.assertIdentical(outputs[0], 'rseqc/tin/summary.txt', 'TIN summary')
        def actual   = Run.sortTieRuns(run.lines(run.output(outputs[1])), [1, 2, 3])
        def expected = Run.sortTieRuns(run.referenceLines('rseqc/tin/tin.xls'), [1, 2, 3])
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
