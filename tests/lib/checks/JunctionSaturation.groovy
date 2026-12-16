package checks

/** RSeQC junction_saturation.py. The crosscheck of tests/rna/rustqc/junction_saturation.nf.test, as a check of the full-size run. */
class JunctionSaturation extends ToolCheck {

    String getName() { 'junction_saturation' }

    List<String> getOutputs() { ['rseqc/junction_saturation/{sample}.junctionSaturation_plot.r'] }

    Map<String, String> getReferences() {
        ['rseqc/junction_saturation/junctionSaturation_plot.r': 'rseqc/junction_saturation/rscript/{sample}.junctionSaturation_plot.r']
    }

    private static Map<String, List<Integer>> parseArrays(List<String> lines) {
        lines.findAll { it ==~ /^[xyzw]=c\(.*\)$/ }.collectEntries { line ->
            [(line[0]): line.substring(4, line.length() - 1).split(',').collect { it as Integer }]
        }
    }

    // Same semantics as junction_saturation.nf.test. Junction saturation re-counts junctions on
    // random 5%..100% subsamples of the reads; RustQC and RSeQC draw from different random streams,
    // so the intermediate points legitimately differ and are not compared. Everything deterministic is:
    //   - x, the sampling percentages
    //   - the 100% point of y (known), z (all) and w (novel) junctions
    //   - z == y + w at every sampling point
    //   - every other line of the R script except pdf(), which embeds a path, and n=min(...)
    // `n=min(a,b,c)` is the lower y limit of the plot: RSeQC 5.0.4 computes it from the FIRST (5%)
    // sampling point of the known, all and novel counts (/1000), which are random, so it differs
    // between the tools (e.g. n=min(102,117,14) vs n=min(102,116,14)) for the same reason as y/z/w.
    // RustQC's own line is checked to follow from its own 5% points.
    void crosscheck(Run run) {
        def actualLines   = run.lines(run.output(outputs[0]))
        def expectedLines = run.referenceLines('rseqc/junction_saturation/junctionSaturation_plot.r')
        def actual   = parseArrays(actualLines)
        def expected = parseArrays(expectedLines)

        assert actual.keySet() == ['x', 'y', 'z', 'w'] as Set : \
            "Expected x/y/z/w arrays in RustQC R script, found: ${actual.keySet()}"
        assert actual.x == expected.x : "Sampling percentages differ: RustQC=${actual.x} upstream=${expected.x}"
        [y: 'known', z: 'all', w: 'novel'].each { key, label ->
            assert actual[key].size() == actual.x.size() : \
                "${label} junctions: ${actual[key].size()} points for ${actual.x.size()} sampling percentages"
            assert actual[key][-1] == expected[key][-1] : \
                "${label} junctions at 100%: RustQC=${actual[key][-1]} upstream=${expected[key][-1]}"
        }
        actual.x.indices.each { i ->
            assert actual.z[i] == actual.y[i] + actual.w[i] : \
                "At ${actual.x[i]}%: all (${actual.z[i]}) != known (${actual.y[i]}) + novel (${actual.w[i]})"
        }
        def n = actualLines.find { it.startsWith('n=min(') }
        assert n == "n=min(${[actual.y, actual.z, actual.w].collect { it[0].intdiv(1000) }.join(',')})" : \
            "RustQC's ${n} does not follow from its 5% sampling points y=${actual.y[0]} z=${actual.z[0]} w=${actual.w[0]}"
        CompareUtils.textMatch(actualLines, expectedLines, ['pdf(', 'y=c(', 'z=c(', 'w=c(', 'n=min('])
    }

    Object regressionView(Run run) {
        def a = parseArrays(run.lines(run.output(outputs[0])))
        return [x: a.x, known_at_100: a.y?.getAt(-1), all_at_100: a.z?.getAt(-1), novel_at_100: a.w?.getAt(-1)]
    }
}
