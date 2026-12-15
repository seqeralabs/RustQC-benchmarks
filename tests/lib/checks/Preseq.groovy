package checks

/** preseq lc_extrap. The crosscheck of tests/rna/rustqc/preseq.nf.test, as a check of the full-size run. */
class Preseq extends ToolCheck {

    String getName() { 'preseq' }

    List<String> getOutputs() { ['preseq/{sample}.lc_extrap.txt'] }

    Map<String, String> getReferences() {
        ['preseq/lc_extrap.txt': 'preseq/{sample}.lc_extrap.txt']
    }

    // As preseq.nf.test: RustQC draws the same std::mt19937 + std::binomial_distribution stream as
    // upstream preseq with the same seed (408, conf/modules.config), so the output is byte-identical
    // on Linux (the full-size run is Linux only; libc++ on macOS draws a different stream)
    void crosscheck(Run run) {
        run.assertIdentical(outputs[0], 'preseq/lc_extrap.txt', 'lc_extrap.txt')
    }

    Object regressionView(Run run) {
        def lines = run.lines(run.output(outputs[0]))
        return [md5: Run.md5(lines), rows: lines.size()]
    }
}
