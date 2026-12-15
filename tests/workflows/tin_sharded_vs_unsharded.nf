/*
 * Test-only workflow for tests/rna/upstream/tin_sharded.nf.test.
 *
 * Runs the upstream RSeQC tin.py twice on the same BAM and BED (the BED nf-core/rnaseq builds
 * from the GTF with gtf2bed): once unsharded (the nf-core module as it is) and once through
 * TIN_SHARDED. The test asserts the two outputs are byte-identical.
 */

include { GUNZIP                           } from '../../modules/nf-core/gunzip/main'
include { GTF2BED                          } from '../../modules/local/gtf2bed'
include { RSEQC_TIN as RSEQC_TIN_UNSHARDED } from '../../modules/nf-core/rseqc/tin/main'
include { TIN_SHARDED                      } from '../../subworkflows/local/tin_sharded/main'

workflow TIN_SHARDED_VS_UNSHARDED {
    take:
    ch_bam_bai  // [ meta, bam, bai ]
    ch_gtf      // gtf (plain or .gz)
    shards      // number of shards

    main:
    ch_gtf_meta = ch_gtf.map { gtf -> [ [:], gtf ] }
    ch_by_type  = ch_gtf_meta.branch { _meta, gtf ->
        gzipped: gtf.name.endsWith('.gz')
        plain:   true
    }
    GUNZIP(ch_by_type.gzipped)
    ch_plain_gtf = ch_by_type.plain.mix(GUNZIP.out.gunzip).map { _meta, gtf -> gtf }

    GTF2BED(ch_plain_gtf)
    ch_bed = GTF2BED.out.bed.first()

    RSEQC_TIN_UNSHARDED(ch_bam_bai, ch_bed)
    TIN_SHARDED(ch_bam_bai, ch_bed, shards)

    emit:
    unsharded_txt = RSEQC_TIN_UNSHARDED.out.txt
    unsharded_xls = RSEQC_TIN_UNSHARDED.out.xls
    sharded_txt   = TIN_SHARDED.out.txt
    sharded_xls   = TIN_SHARDED.out.xls
}
