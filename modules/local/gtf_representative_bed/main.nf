/*
 * BED12 of one representative transcript per gene (bin/gtf_representative_bed.py), chosen as
 * RustQC chooses the transcripts it profiles for geneBody_coverage. Input of RSEQC_GENEBODYCOVERAGE.
 * Runs in the RSeQC image only because it has python3.
 */
process GTF_REPRESENTATIVE_BED {
    tag "$gtf"
    label 'process_single'

    conda "${moduleDir}/../../nf-core/rseqc/splitbam/environment.yml"
    container "${ workflow.containerEngine in ['singularity', 'apptainer'] && !task.ext.singularity_pull_docker_container ?
        'https://community-cr-prod.seqera.io/docker/registry/v2/blobs/sha256/6f/6f44b7933e2c2b1a340dc9485869974eb032d34e81af83716eb381964ee3e5e7/data' :
        'community.wave.seqera.io/library/rseqc_r-base:2e29d2dfda9cef15' }"

    input:
    path gtf

    output:
    path '*.representative.bed', emit: bed
    tuple val("${task.process}"), val('python'), eval("python3 --version | sed 's/Python //'"), emit: versions_python, topic: versions

    when:
    task.ext.when == null || task.ext.when

    script:
    """
    gtf_representative_bed.py \\
        $gtf \\
        > ${gtf.baseName}.representative.bed
    """

    stub:
    """
    touch ${gtf.baseName}.representative.bed
    """
}
