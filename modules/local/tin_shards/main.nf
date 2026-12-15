/*
 * Helpers of the sharded upstream TIN (subworkflows/local/tin_sharded): split the BED into shards that
 * RSeQC tin.py runs on in parallel, and merge the shards' results into the files an unsharded tin.py
 * writes (bin/tin_shards.py explains how, and why the summary is recomputed). Both run in the RSeQC
 * environment of the nf-core RSEQC_TIN module (python with numpy, the numpy tin.py itself uses).
 */

process TIN_SPLIT {
    tag "$bed"
    label 'process_single'

    conda "${moduleDir}/../../nf-core/rseqc/tin/environment.yml"
    // the container of modules/nf-core/rseqc/tin/main.nf
    container "${ workflow.containerEngine in ['singularity', 'apptainer'] && !task.ext.singularity_pull_docker_container ?
        'https://community-cr-prod.seqera.io/docker/registry/v2/blobs/sha256/6f/6f44b7933e2c2b1a340dc9485869974eb032d34e81af83716eb381964ee3e5e7/data' :
        'community.wave.seqera.io/library/rseqc_r-base:2e29d2dfda9cef15' }"

    input:
    path bed
    val shards

    output:
    path "shard_*.bed", emit: beds
    path "order.tsv"  , emit: order

    when:
    task.ext.when == null || task.ext.when

    script:
    """
    tin_shards.py split --bed $bed --shards $shards
    """

    stub:
    """
    cp $bed shard_0000.bed
    printf '#shards\\t1\\n' > order.tsv
    """
}

process TIN_MERGE {
    tag "$meta.id"
    label 'process_single'

    conda "${moduleDir}/../../nf-core/rseqc/tin/environment.yml"
    container "${ workflow.containerEngine in ['singularity', 'apptainer'] && !task.ext.singularity_pull_docker_container ?
        'https://community-cr-prod.seqera.io/docker/registry/v2/blobs/sha256/6f/6f44b7933e2c2b1a340dc9485869974eb032d34e81af83716eb381964ee3e5e7/data' :
        'community.wave.seqera.io/library/rseqc_r-base:2e29d2dfda9cef15' }"

    input:
    tuple val(meta), path(xls, stageAs: 'shard?/*')   // the shards' tin.xls, in shard order
    path order

    output:
    tuple val(meta), path("*.summary.txt"), emit: txt
    tuple val(meta), path("*.tin.xls")    , emit: xls

    when:
    task.ext.when == null || task.ext.when

    script:
    def prefix = task.ext.prefix ?: "${meta.id}"
    """
    tin_shards.py merge --order $order --bam-name ${meta.bam_name} --prefix $prefix $xls
    """

    stub:
    def prefix = task.ext.prefix ?: "${meta.id}"
    """
    touch ${prefix}.summary.txt ${prefix}.tin.xls
    """
}
