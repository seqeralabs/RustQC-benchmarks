/*
 * RSeQC geneBody_coverage.py (5.0.4). There is no nf-core module for it; this follows the
 * nf-core/rseqc modules (same image as RSEQC_SPLITBAM).
 */
process RSEQC_GENEBODYCOVERAGE {
    tag "$meta.id"
    label 'process_medium'

    conda "${moduleDir}/../../nf-core/rseqc/splitbam/environment.yml"
    container "${ workflow.containerEngine in ['singularity', 'apptainer'] && !task.ext.singularity_pull_docker_container ?
        'https://community-cr-prod.seqera.io/docker/registry/v2/blobs/sha256/6f/6f44b7933e2c2b1a340dc9485869974eb032d34e81af83716eb381964ee3e5e7/data' :
        'community.wave.seqera.io/library/rseqc_r-base:2e29d2dfda9cef15' }"

    input:
    tuple val(meta), path(bam), path(bai)
    path bed

    output:
    tuple val(meta), path("*.geneBodyCoverage.txt")      , emit: txt
    // optional: a shard (ext.shard) whose coverage is constant makes the script fail after it wrote the table
    tuple val(meta), path("*.geneBodyCoverage.r")        , emit: rscript, optional: true
    tuple val(meta), path("*.geneBodyCoverage.curves.pdf"), emit: pdf, optional: true
    tuple val("${task.process}"), val('rseqc'), eval('geneBody_coverage.py --version | sed "s/geneBody_coverage.py //"'), emit: versions_rseqc, topic: versions

    when:
    task.ext.when == null || task.ext.when

    script:
    def args   = task.ext.args ?: ''
    def prefix = task.ext.prefix ?: "${meta.id}"
    // ext.shard: a shard of subworkflows/local/genebody_sharded. The script ends by scaling the coverage
    // to 0-1 for the R plot, which divides by zero when a shard's row is constant (e.g. all zeros); the
    // table is written before that, and is all the merge reads. Only that failure, with a table, is tolerated.
    def run = """geneBody_coverage.py \\
        -i $bam \\
        -r $bed \\
        -o $prefix \\
        $args"""
    def tolerant = """status=0
        $run 2> gene_body.err || status=\$?
        cat gene_body.err >&2
        if [ \$status -ne 0 ]; then
            grep -q ZeroDivisionError gene_body.err && [ \$(wc -l < ${prefix}.geneBodyCoverage.txt) -gt 1 ] || exit \$status
        fi"""
    """
    ${task.ext.shard ? tolerant : run}
    """

    stub:
    def prefix = task.ext.prefix ?: "${meta.id}"
    """
    touch ${prefix}.geneBodyCoverage.txt
    touch ${prefix}.geneBodyCoverage.r
    touch ${prefix}.geneBodyCoverage.curves.pdf
    """
}
