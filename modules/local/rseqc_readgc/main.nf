/*
 * RSeQC read_GC.py (5.0.4). There is no nf-core module for it; this follows the nf-core/rseqc
 * modules (same image as RSEQC_SPLITBAM).
 */
process RSEQC_READGC {
    tag "$meta.id"
    label 'process_medium'

    conda "${moduleDir}/../../nf-core/rseqc/splitbam/environment.yml"
    container "${ workflow.containerEngine in ['singularity', 'apptainer'] && !task.ext.singularity_pull_docker_container ?
        'https://community-cr-prod.seqera.io/docker/registry/v2/blobs/sha256/6f/6f44b7933e2c2b1a340dc9485869974eb032d34e81af83716eb381964ee3e5e7/data' :
        'community.wave.seqera.io/library/rseqc_r-base:2e29d2dfda9cef15' }"

    input:
    tuple val(meta), path(bam), path(bai)

    output:
    tuple val(meta), path("*.GC.xls")     , emit: xls
    tuple val(meta), path("*.GC_plot.r")  , emit: rscript
    tuple val(meta), path("*.GC_plot.pdf"), emit: pdf, optional: true
    tuple val("${task.process}"), val('rseqc'), eval('read_GC.py --version | sed "s/read_GC.py //"'), emit: versions_rseqc, topic: versions

    when:
    task.ext.when == null || task.ext.when

    script:
    def args   = task.ext.args ?: ''
    def prefix = task.ext.prefix ?: "${meta.id}"
    """
    read_GC.py \\
        -i $bam \\
        -o $prefix \\
        $args
    """

    stub:
    def prefix = task.ext.prefix ?: "${meta.id}"
    """
    touch ${prefix}.GC.xls
    touch ${prefix}.GC_plot.r
    touch ${prefix}.GC_plot.pdf
    """
}
