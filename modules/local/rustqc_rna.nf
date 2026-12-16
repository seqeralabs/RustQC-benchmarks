/*
 * Runs `rustqc rna` on one alignment file: BAM (with its index), CRAM (with its index and the
 * reference FASTA) or SAM (no index).
 *
 * Besides the index, the `bai` slot may carry auxiliary files, staged with the alignment file:
 *   *.bed                      split_bam regions: adds `--split-bam-bed <file>`
 *   *.fa, *.fasta, *.fna[.gz]  reference FASTA (CRAM): adds `--reference <file>`; give its .fai too
 * so that callers keep the (meta, alignment, index) shape. A flag already in `ext.args`
 * is not added a second time.
 */
process RUSTQC_RNA {
    tag "$meta.id"
    label 'process_high'

    container "${params.rustqc_image ?: 'ghcr.io/seqeralabs/rustqc:dev'}"

    input:
    tuple val(meta), path(bam), path(bai)  // bai: the index, or [] for SAM, plus optional auxiliary files
    path gtf

    output:
    tuple val(meta), path("rustqc"), emit: results
    path "versions.yml",                emit: versions

    when:
    task.ext.when == null || task.ext.when

    script:
    def args           = task.ext.args ?: ''
    def args2          = task.ext.args2 ?: ''   // appended after args: a profile adds options without repeating args
    def prefix         = task.ext.prefix ?: "${meta.id}"
    def paired_flag    = meta.single_end ? '' : '--paired'
    def dup_flag       = params.skip_dup_check ? '--skip-dup-check' : ''
    def config_flag    = params.rustqc_config ? "--config ${params.rustqc_config}" : ''
    def biotype_flag   = params.biotype_attribute ? "--biotype-attribute ${params.biotype_attribute}" : ''
    def aux            = bai instanceof List ? bai : (bai ? [ bai ] : [])
    def split_bed      = aux.find { it.name.endsWith('.bed') }
    def reference      = aux.find { it.name ==~ /.*\.(fa|fasta|fna)(\.gz)?/ }
    def split_flag     = split_bed && !args.contains('--split-bam-bed') ? "--split-bam-bed ${split_bed.name}" : ''
    def reference_flag = reference && !args.contains('--reference') ? "--reference ${reference.name}" : ''
    def stranded_flag  = meta.strandedness == 'forward' ? '--stranded forward' : meta.strandedness == 'reverse' ? '--stranded reverse' : '--stranded unstranded'
    """
    rustqc rna \\
        ${bam} \\
        --gtf ${gtf} \\
        --sample-name ${prefix} \\
        ${paired_flag} \\
        ${stranded_flag} \\
        --threads ${task.cpus} \\
        --outdir rustqc \\
        ${dup_flag} \\
        ${config_flag} \\
        ${biotype_flag} \\
        ${split_flag} \\
        ${reference_flag} \\
        ${args} \\
        ${args2}

    cat <<-END_VERSIONS > versions.yml
    "${task.process}":
        rustqc: \$(rustqc -V | sed 's/rustqc //')
    END_VERSIONS
    """

    stub:
    def prefix = task.ext.prefix ?: "${meta.id}"
    """
    mkdir -p rustqc/dupradar rustqc/featurecounts rustqc/qualimap rustqc/bigwig \\
        rustqc/rseqc/bam_stat rustqc/rseqc/infer_experiment \\
        rustqc/rseqc/read_duplication rustqc/rseqc/read_distribution \\
        rustqc/rseqc/junction_annotation rustqc/rseqc/junction_saturation \\
        rustqc/rseqc/inner_distance

    touch rustqc/dupradar/${prefix}_dupMatrix.txt
    touch rustqc/dupradar/${prefix}_intercept_slope.txt
    touch rustqc/featurecounts/${prefix}.featureCounts.tsv
    touch rustqc/featurecounts/${prefix}.featureCounts.tsv.summary
    touch rustqc/qualimap/rnaseq_qc_results.txt
    touch rustqc/rseqc/bam_stat/${prefix}.bam_stat.txt
    touch rustqc/rseqc/infer_experiment/${prefix}.infer_experiment.txt
    touch rustqc/rseqc/read_duplication/${prefix}.pos.DupRate.xls
    touch rustqc/rseqc/read_duplication/${prefix}.seq.DupRate.xls
    touch rustqc/rseqc/read_distribution/${prefix}.read_distribution.txt
    touch rustqc/rseqc/junction_annotation/${prefix}.junction.bed
    touch rustqc/rseqc/junction_annotation/${prefix}.junction.xls
    touch rustqc/rseqc/junction_saturation/${prefix}.junctionSaturation_plot.r
    touch rustqc/rseqc/inner_distance/${prefix}.inner_distance.txt
    touch rustqc/rseqc/inner_distance/${prefix}.inner_distance_freq.txt
    touch rustqc/bigwig/${prefix}.bigWig
    touch rustqc/bigwig/${prefix}.forward.bigWig
    touch rustqc/bigwig/${prefix}.reverse.bigWig

    cat <<-END_VERSIONS > versions.yml
    "${task.process}":
        rustqc: 0.0.0-stub
    END_VERSIONS
    """
}
