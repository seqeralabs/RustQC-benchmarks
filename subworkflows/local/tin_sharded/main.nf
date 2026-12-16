/*
 * Upstream RSeQC tin.py, in parallel: the BED is split into `shards` shards (modules/local/tin_shards,
 * bin/tin_shards.py), the nf-core RSEQC_TIN module runs on each with the same arguments, and the
 * shards are merged into the tin.xls and summary.txt that one unsharded tin.py run writes (byte for
 * byte; tests/rna/upstream/tin_sharded.nf.test). tin.py is single-threaded and takes hours on a
 * full-size BAM: this is the only place the pipeline runs it, with `shards = 1` as the plain run.
 */

include { RSEQC_TIN as RSEQC_TIN_SHARD } from '../../../modules/nf-core/rseqc/tin/main'
include { TIN_SPLIT; TIN_MERGE         } from '../../../modules/local/tin_shards/main'

workflow TIN_SHARDED {

    take:
    ch_bam_bai  // value channel: [ meta, bam, bai ]
    ch_bed      // value channel: gene model, 12-column BED
    shards      // number of shards (a value)

    main:

    TIN_SPLIT(ch_bed, shards)

    // One RSEQC_TIN task per shard: [ meta + shard + bam name, bam, bai ] and the shard's BED
    ch_shard_in = ch_bam_bai
        .combine(TIN_SPLIT.out.beds.flatten())
        .map { meta, bam, bai, bed ->
            [ meta + [ shard: (bed.name =~ /(\d+)/)[0][1] as int, bam_name: bam.name ], bam, bai, bed ]
        }
    RSEQC_TIN_SHARD(
        ch_shard_in.map { meta, bam, bai, _bed -> [ meta, bam, bai ] },
        ch_shard_in.map { _meta, _bam, _bai, bed -> bed },
    )

    // The shards' xls, in shard order, one tuple per sample
    ch_xls = RSEQC_TIN_SHARD.out.xls
        .map { meta, xls -> [ meta.findAll { k, _v -> k != 'shard' }, meta.shard, xls ] }
        .groupTuple(by: 0)
        .map { meta, ids, files ->
            def sorted = (0..<ids.size()).toList().sort { ids[it] }
            [ meta, sorted.collect { files[it] } ]
        }
    TIN_MERGE(ch_xls, TIN_SPLIT.out.order.first())

    emit:
    txt      = TIN_MERGE.out.txt                        // [ meta, <sample>.summary.txt ]
    xls      = TIN_MERGE.out.xls                        // [ meta, <sample>.tin.xls ]
    versions = RSEQC_TIN_SHARD.out.versions_rseqc       // [ process, tool, version ]
}
