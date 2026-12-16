/*
 * Test-only workflow for tests/rna/threads/threads.nf.test.
 *
 * Runs RUSTQC_RNA twice on the same inputs, with 1 thread (ONE) and with several (MANY): the
 * thread counts are set per run in tests/rna/threads/threads.config. RustQC's output must not
 * depend on the thread count, because chromosomes are partitioned among the workers and every
 * accumulator's merge() has to be order-independent (RustQC CLAUDE.md, "Single-pass architecture").
 * Two subworkflows keep the process name RUSTQC_RNA, so the ext.args of conf/modules.config (fixed
 * seeds) apply to both runs.
 */

include { RUSTQC_RNA } from '../../modules/local/rustqc_rna'

workflow ONE {
    take:
    ch_bam  // [ meta, bam, bai ]
    ch_gtf  // gtf

    main:
    RUSTQC_RNA(ch_bam, ch_gtf)

    emit:
    results  = RUSTQC_RNA.out.results
    versions = RUSTQC_RNA.out.versions
}

workflow MANY {
    take:
    ch_bam  // [ meta, bam, bai ]
    ch_gtf  // gtf

    main:
    RUSTQC_RNA(ch_bam, ch_gtf)

    emit:
    results  = RUSTQC_RNA.out.results
    versions = RUSTQC_RNA.out.versions
}

workflow RUSTQC_THREADS {
    take:
    ch_bam  // [ meta, bam, bai ]
    ch_gtf  // gtf

    main:
    ONE(ch_bam, ch_gtf)
    MANY(ch_bam, ch_gtf)

    emit:
    one           = ONE.out.results
    many          = MANY.out.results
    one_versions  = ONE.out.versions
    many_versions = MANY.out.versions
}
