package checks

/**
 * bigWig coverage tracks against bedtools genomecov 2.31.1 + bedClip + bedGraphToBigWig
 * (nf-core/rnaseq's chains, run by the pipeline). bigWig bytes differ between writers, so
 * RustQC's tracks are decoded to bedGraph (UCSC bigWigToBedGraph) and compared with the
 * clipped bedGraph that the upstream chain feeds to bedGraphToBigWig, interval by interval.
 *
 * RustQC writes `forward` and `reverse` only for stranded libraries and skips a track without
 * coverage; the upstream chains always run, so a missing RustQC track must have an empty
 * reference (or be a strand track of an unstranded library, which RustQC does not write).
 */
class BigWig extends ToolCheck {

    static final Map<String, String> TRACKS = [
        combined: '{sample}.bigWig',
        forward : '{sample}.forward.bigWig',
        reverse : '{sample}.reverse.bigWig',
    ].asImmutable()

    String getName() { 'bigwig' }

    // Only the combined track is written for every library
    List<String> getOutputs() { ['bigwig/{sample}.bigWig'] }

    Map<String, String> getReferences() {
        Map<String, String> refs = [:]
        for (String track : TRACKS.keySet()) {
            refs.put("bigwig/" + track + ".bedGraph", "bigwig/bedgraph/{sample}." + track + ".bedGraph")
        }
        return refs
    }

    void crosscheck(Run run) {
        boolean stranded = (run.ds.meta.strandedness as String) in ['forward', 'reverse']
        TRACKS.each { track, file ->
            def reference = run.referenceLines("bigwig/${track}.bedGraph")
            def bigWig = run.output("bigwig/${file}")
            if (bigWig.isFile()) {
                CompareUtils.bedGraphMatch(CompareUtils.bedGraphFromBigWig(bigWig.toPath()), reference)
            } else if (track != 'combined' && stranded) {
                assert reference.every { it.trim() == '' } :
                    "RustQC did not write the ${track} track, but bedtools genomecov found coverage on that strand (${reference.size()} intervals)"
            }
        }
    }

    // Interval count + md5 of each decoded track
    Object regressionView(Run run) {
        return TRACKS.collectEntries { track, file ->
            def bigWig = run.output("bigwig/${file}")
            if (!bigWig.isFile()) return [(track): null]
            def bedGraph = CompareUtils.bedGraphFromBigWig(bigWig.toPath())
            [(track): [intervals: bedGraph.size(), md5: CompareUtils.md5BedGraphLines(bedGraph)]]
        }
    }
}
