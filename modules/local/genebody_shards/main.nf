/*
 * Helpers of the sharded upstream geneBody_coverage.py (subworkflows/local/genebody_sharded): split the
 * BED into shards that the script runs on in parallel, and merge the shards' coverage tables into the
 * files an unsharded run writes (bin/genebody_shards.py explains why the sums can be added exactly).
 * Both run in the RSeQC environment of the RSEQC_GENEBODYCOVERAGE module (python with numpy).
 */

process GENEBODY_SPLIT {
    tag "$bed"
    label 'process_single'

    conda "${moduleDir}/../../nf-core/rseqc/splitbam/environment.yml"
    // the container of modules/local/rseqc_genebodycoverage
    container "${ workflow.containerEngine in ['singularity', 'apptainer'] && !task.ext.singularity_pull_docker_container ?
        'https://community-cr-prod.seqera.io/docker/registry/v2/blobs/sha256/6f/6f44b7933e2c2b1a340dc9485869974eb032d34e81af83716eb381964ee3e5e7/data' :
        'community.wave.seqera.io/library/rseqc_r-base:2e29d2dfda9cef15' }"

    input:
    path bed
    val shards

    output:
    path "shard_*.bed", emit: beds

    when:
    task.ext.when == null || task.ext.when

    script:
    """
    genebody_shards.py split --bed $bed --shards $shards
    """

    stub:
    """
    cp $bed shard_0000.bed
    """
}

process GENEBODY_MERGE {
    tag "$meta.id"
    label 'process_single'

    conda "${moduleDir}/../../nf-core/rseqc/splitbam/environment.yml"
    container "${ workflow.containerEngine in ['singularity', 'apptainer'] && !task.ext.singularity_pull_docker_container ?
        'https://community-cr-prod.seqera.io/docker/registry/v2/blobs/sha256/6f/6f44b7933e2c2b1a340dc9485869974eb032d34e81af83716eb381964ee3e5e7/data' :
        'community.wave.seqera.io/library/rseqc_r-base:2e29d2dfda9cef15' }"

    input:
    tuple val(meta), path(txt, stageAs: 'shard?/*')   // the shards' geneBodyCoverage.txt

    output:
    tuple val(meta), path("*.geneBodyCoverage.txt")       , emit: txt
    tuple val(meta), path("*.geneBodyCoverage.r")         , emit: rscript
    tuple val(meta), path("*.geneBodyCoverage.curves.pdf"), emit: pdf, optional: true

    when:
    task.ext.when == null || task.ext.when

    script:
    def prefix = task.ext.prefix ?: "${meta.id}"
    """
    genebody_shards.py merge --bam-name ${meta.bam_name} --prefix $prefix $txt
    """

    stub:
    def prefix = task.ext.prefix ?: "${meta.id}"
    """
    touch ${prefix}.geneBodyCoverage.txt ${prefix}.geneBodyCoverage.r ${prefix}.geneBodyCoverage.curves.pdf
    """
}
