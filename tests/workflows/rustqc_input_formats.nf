/*
 * Test-only workflow for tests/rna/rustqc/input_formats.nf.test.
 *
 * Makes a CRAM 3.0, a CRAM 3.1 and a SAM copy of one BAM (with samtools) and runs RUSTQC_RNA on
 * the BAM and on each copy, with the same sample name, so that the outputs can be compared.
 *
 * The BAM is first passed through `samtools calmd`, which adds the NM and MD tags that CRAM
 * does not store but regenerates from the reference when decoding: that way the BAM carries the
 * tags RustQC rebuilds for the CRAM copies (`--cram-decode-md auto`) and the runs are comparable.
 */

include { RUSTQC_RNA } from '../../modules/local/rustqc_rna'

process ALIGNMENT_COPIES {
    tag "$meta.id"
    label 'process_single'

    conda "${moduleDir}/../../modules/nf-core/samtools/flagstat/environment.yml"
    container "${workflow.containerEngine in ['singularity', 'apptainer'] && !task.ext.singularity_pull_docker_container
        ? 'https://community-cr-prod.seqera.io/docker/registry/v2/blobs/sha256/87/87660348a4d032cc08d6ac8101ff9d4d27164300d39c9472043bb5001f9ba801/data'
        : 'community.wave.seqera.io/library/htslib_samtools:1.25--704fb80d75745bd4'}"

    input:
    tuple val(meta), path(bam)
    path fasta

    output:
    tuple val(meta), path("bam/*.bam"), path("bam/*.bam.bai")                         , emit: bam
    tuple val(meta), path("cram30/*.cram"), path("cram30/*.cram.crai")                , emit: cram30
    tuple val(meta), path("cram31/*.cram"), path("cram31/*.cram.crai")                , emit: cram31
    tuple val(meta), path("sam/*.sam")                                                , emit: sam
    path "*.fai"                                                                      , emit: fai

    script:
    def prefix = meta.id
    """
    mkdir bam cram30 cram31 sam
    samtools faidx ${fasta}
    samtools calmd -b ${bam} ${fasta} > bam/${prefix}.bam
    samtools index bam/${prefix}.bam
    samtools view -C --output-fmt-option version=3.0 -T ${fasta} -o cram30/${prefix}.cram bam/${prefix}.bam
    samtools index cram30/${prefix}.cram
    samtools view -C --output-fmt-option version=3.1 -T ${fasta} -o cram31/${prefix}.cram bam/${prefix}.bam
    samtools index cram31/${prefix}.cram
    samtools view -h -o sam/${prefix}.sam bam/${prefix}.bam
    """
}

workflow RUSTQC_INPUT_FORMATS {
    take:
    ch_bam    // [ meta, bam ]
    ch_gtf    // gtf
    ch_fasta  // reference FASTA of the BAM

    main:
    ALIGNMENT_COPIES(ch_bam, ch_fasta)

    // Same sample name for every format. CRAM gets its index, the reference and the reference
    // index (RUSTQC_RNA turns the FASTA into `--reference`); SAM has no index.
    ch_fasta_fai = ch_fasta.combine(ALIGNMENT_COPIES.out.fai)
    ch_in = channel.empty()
        .mix(ALIGNMENT_COPIES.out.bam.map{ meta, bam, bai -> [ meta + [ format: 'bam' ], bam, bai ] })
        .mix(ALIGNMENT_COPIES.out.cram30.combine(ch_fasta_fai).map{ meta, cram, crai, fasta, fai -> [ meta + [ format: 'cram30' ], cram, [ crai, fasta, fai ] ] })
        .mix(ALIGNMENT_COPIES.out.cram31.combine(ch_fasta_fai).map{ meta, cram, crai, fasta, fai -> [ meta + [ format: 'cram31' ], cram, [ crai, fasta, fai ] ] })
        .mix(ALIGNMENT_COPIES.out.sam.map{ meta, sam -> [ meta + [ format: 'sam' ], sam, [] ] })

    RUSTQC_RNA(ch_in, ch_gtf)

    emit:
    results = RUSTQC_RNA.out.results  // [ meta (with .format), rustqc/ ]
}
