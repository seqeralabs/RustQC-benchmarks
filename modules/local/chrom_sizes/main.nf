/*
 * Reference names and lengths from the @SQ lines of a BAM header: the chrom.sizes file that
 * bedClip and bedGraphToBigWig need (nf-core/rnaseq takes it from the genome FASTA index).
 */
process BAM_CHROM_SIZES {
    tag "$meta.id"
    label 'process_single'

    conda "${moduleDir}/../../nf-core/samtools/flagstat/environment.yml"
    container "${workflow.containerEngine in ['singularity', 'apptainer'] && !task.ext.singularity_pull_docker_container
        ? 'https://community-cr-prod.seqera.io/docker/registry/v2/blobs/sha256/87/87660348a4d032cc08d6ac8101ff9d4d27164300d39c9472043bb5001f9ba801/data'
        : 'community.wave.seqera.io/library/htslib_samtools:1.25--704fb80d75745bd4'}"

    input:
    tuple val(meta), path(bam), path(bai)

    output:
    tuple val(meta), path("${meta.id}.chrom.sizes"), emit: sizes
    tuple val("${task.process}"), val('samtools'), eval("samtools version | sed '1!d;s/.* //'"), emit: versions_samtools, topic: versions

    when:
    task.ext.when == null || task.ext.when

    script:
    """
    samtools view -H ${bam} \\
        | awk -F'\\t' -v OFS='\\t' '\$1 == "@SQ" { sn = ""; ln = ""; for (i = 2; i <= NF; i++) { if (\$i ~ /^SN:/) sn = substr(\$i, 4); if (\$i ~ /^LN:/) ln = substr(\$i, 4) } print sn, ln }' \\
        > ${meta.id}.chrom.sizes
    """

    stub:
    """
    touch ${meta.id}.chrom.sizes
    """
}
