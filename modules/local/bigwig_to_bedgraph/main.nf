/*
 * Decodes RustQC's bigWig tracks to bedGraph (UCSC bigWigToBedGraph), for the full-size comparison:
 * the checks library (tests/lib/checks/BigWig.groovy) compares the decoded intervals with the upstream
 * bedGraph, and FULLSIZE_COMPARE runs in an image without the UCSC tools. The small datasets decode
 * in the nf-test `then` block with the same tool and version (CompareUtils.BIGWIGTOBEDGRAPH_IMAGE).
 */
process BIGWIG_TO_BEDGRAPH {
    tag "$meta.id"
    label 'process_single'

    conda "bioconda::ucsc-bigwigtobedgraph=469"
    container 'quay.io/biocontainers/ucsc-bigwigtobedgraph:469--h664eb37_1'

    input:
    tuple val(meta), path(rustqc)   // RustQC's output directory: bigwig/*.bigWig

    output:
    tuple val(meta), path("bigwig_decoded"), emit: decoded

    when:
    task.ext.when == null || task.ext.when

    script:
    """
    mkdir bigwig_decoded
    shopt -s nullglob
    for bw in $rustqc/bigwig/*.bigWig; do
        bigWigToBedGraph \$bw stdout > bigwig_decoded/\$(basename \$bw).bedGraph
    done
    """

    stub:
    """
    mkdir bigwig_decoded
    """
}
