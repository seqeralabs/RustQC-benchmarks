/*
 * Test-only workflow for tests/rna/upstream/genebody_sharded.nf.test.
 *
 * Runs the upstream RSeQC geneBody_coverage.py twice on the same BAM and BED (the representative
 * transcript BED the pipeline builds from the GTF): once unsharded (the module as it is) and once
 * through GENEBODY_SHARDED. The test asserts the two outputs are byte-identical.
 */

include { GUNZIP                                      } from '../../modules/nf-core/gunzip/main'
include { GTF_REPRESENTATIVE_BED                      } from '../../modules/local/gtf_representative_bed'
include { RSEQC_GENEBODYCOVERAGE as GENEBODY_UNSHARDED } from '../../modules/local/rseqc_genebodycoverage'
include { GENEBODY_SHARDED                            } from '../../subworkflows/local/genebody_sharded/main'

workflow GENEBODY_SHARDED_VS_UNSHARDED {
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

    GTF_REPRESENTATIVE_BED(ch_plain_gtf)
    ch_bed = GTF_REPRESENTATIVE_BED.out.bed.first()

    GENEBODY_UNSHARDED(ch_bam_bai, ch_bed)
    GENEBODY_SHARDED(ch_bam_bai, ch_bed, shards)

    emit:
    unsharded_txt = GENEBODY_UNSHARDED.out.txt
    unsharded_r   = GENEBODY_UNSHARDED.out.rscript
    sharded_txt   = GENEBODY_SHARDED.out.txt
    sharded_r     = GENEBODY_SHARDED.out.rscript
}
