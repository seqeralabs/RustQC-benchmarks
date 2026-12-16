/*
 * Test-only process for tests/rna/rustqc/options/*.nf.test: runs `rustqc rna` once per input
 * tuple with the exact flags the test gives, to compare the runs with each other.
 *
 * Unlike modules/local/rustqc_rna.nf it adds no flags of its own, takes several BAMs per run,
 * and does not fail when RustQC exits with an error: the exit code and the log are outputs, so
 * that a test can check that an invalid invocation is rejected with the documented message.
 *
 * Paths in `args` are relative to the task directory: the BAMs are linked to
 * input/<sample>.bam (+ .bai) so that the sample name RustQC derives from the file is <sample>.
 * The output directory is <run_id>/.
 */
process RUSTQC_OPTION_RUN {
    tag "$run_id"
    label 'process_medium'

    container "${params.rustqc_image ?: 'ghcr.io/seqeralabs/rustqc:dev'}"

    input:
    // samples:   sample names, one per BAM (the BAMs and indexes in the same order)
    // gtf:       the annotation, or [] for none
    // config:    a --config file, or []
    // args:      the other `rustqc rna` flags
    tuple val(run_id), val(samples), path(bams), path(bais), path(gtf), path(config), val(args)

    output:
    tuple val(run_id), path("${run_id}"), emit: results
    tuple val(run_id), path("${run_id}.exit"), path("${run_id}.log"), emit: status

    script:
    def sample_list = samples instanceof List ? samples : [ samples ]
    def bam_list    = bams instanceof List ? bams : [ bams ]
    def bai_list    = bais instanceof List ? bais : [ bais ]
    def links       = [ sample_list, bam_list, bai_list ].transpose().collect { s, b, i ->
        "ln -s \"\$PWD/${b}\" input/${s}.bam\nln -s \"\$PWD/${i}\" input/${s}.bam.bai"
    }.join('\n')
    def inputs      = sample_list.collect { "input/${it}.bam" }.join(' ')
    def gtf_flag    = gtf ? "--gtf ${gtf}" : ''
    def config_flag = config ? "--config ${config}" : ''
    """
    mkdir -p input ${run_id}
    ${links}

    RUSTQC_EXIT=0
    rustqc rna ${inputs} ${gtf_flag} ${config_flag} ${args} --outdir ${run_id} > ${run_id}.log 2>&1 || RUSTQC_EXIT=\$?
    echo \$RUSTQC_EXIT > ${run_id}.exit
    """
}
