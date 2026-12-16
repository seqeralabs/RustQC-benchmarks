/*
 * Test-only workflow for tests/rna/matrix/threads.nf.test.
 *
 * Runs RUSTQC_RNA twice on the same inputs: once in ONE_THREAD and once in MULTI_THREAD. The
 * two differ only in the CPUs the task gets, which the module passes on as `--threads`
 * (tests/rna/matrix/threads.config). Two subworkflows instead of process aliases keep the
 * process name RUSTQC_RNA, so the ext.args in conf/modules.config (fixed seeds) apply to both
 * runs unchanged, as in tests/workflows/rustqc_release_regression.nf.
 */

include { RUSTQC_RNA } from '../../modules/local/rustqc_rna'

workflow ONE_THREAD {
    take:
    ch_bam  // [ meta, bam, bai ]
    ch_gtf  // gtf

    main:
    RUSTQC_RNA(ch_bam, ch_gtf)

    emit:
    results = RUSTQC_RNA.out.results
}

workflow MULTI_THREAD {
    take:
    ch_bam  // [ meta, bam, bai ]
    ch_gtf  // gtf

    main:
    RUSTQC_RNA(ch_bam, ch_gtf)

    emit:
    results = RUSTQC_RNA.out.results
}

workflow RUSTQC_THREADS {
    take:
    ch_bam  // [ meta, bam, bai ]
    ch_gtf  // gtf

    main:
    ONE_THREAD(ch_bam, ch_gtf)
    MULTI_THREAD(ch_bam, ch_gtf)

    emit:
    one   = ONE_THREAD.out.results
    multi = MULTI_THREAD.out.results
}
