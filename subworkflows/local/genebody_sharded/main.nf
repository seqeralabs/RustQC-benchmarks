/*
 * Upstream RSeQC geneBody_coverage.py, in parallel: the BED is split into `shards` shards
 * (modules/local/genebody_shards, bin/genebody_shards.py), RSEQC_GENEBODYCOVERAGE runs on each with the
 * same arguments, and the shards' coverage tables are summed into the .geneBodyCoverage.txt and .r that one
 * unsharded run writes (byte for byte; tests/rna/upstream/genebody_sharded.nf.test). The script is
 * single-threaded and walks the BED one transcript at a time: this is the only place the pipeline runs
 * it, with `shards = 1` as the plain run.
 */

include { RSEQC_GENEBODYCOVERAGE as RSEQC_GENEBODYCOVERAGE_SHARD } from '../../../modules/local/rseqc_genebodycoverage'
include { GENEBODY_SPLIT; GENEBODY_MERGE                         } from '../../../modules/local/genebody_shards/main'

workflow GENEBODY_SHARDED {

    take:
    ch_bam_bai  // value channel: [ meta, bam, bai ]
    ch_bed      // value channel: the transcripts to profile, 12-column BED
    shards      // number of shards (a value)

    main:

    GENEBODY_SPLIT(ch_bed, shards)

    // One task per shard: [ meta + shard + bam name, bam, bai ] and the shard's BED
    ch_shard_in = ch_bam_bai
        .combine(GENEBODY_SPLIT.out.beds.flatten())
        .map { meta, bam, bai, bed ->
            [ meta + [ shard: (bed.name =~ /(\d+)/)[0][1] as int, bam_name: bam.name ], bam, bai, bed ]
        }
    RSEQC_GENEBODYCOVERAGE_SHARD(
        ch_shard_in.map { meta, bam, bai, _bed -> [ meta, bam, bai ] },
        ch_shard_in.map { _meta, _bam, _bai, bed -> bed },
    )

    // The shards' tables, one tuple per sample (the sum does not depend on their order)
    ch_txt = RSEQC_GENEBODYCOVERAGE_SHARD.out.txt
        .map { meta, txt -> [ meta.findAll { k, _v -> k != 'shard' }, meta.shard, txt ] }
        .groupTuple(by: 0)
        .map { meta, ids, files ->
            def sorted = (0..<ids.size()).toList().sort { ids[it] }
            [ meta, sorted.collect { files[it] } ]
        }
    GENEBODY_MERGE(ch_txt)

    emit:
    txt      = GENEBODY_MERGE.out.txt                        // [ meta, <sample>.geneBodyCoverage.txt ]
    rscript  = GENEBODY_MERGE.out.rscript                    // [ meta, <sample>.geneBodyCoverage.r ]
    pdf      = GENEBODY_MERGE.out.pdf                        // [ meta, <sample>.geneBodyCoverage.curves.pdf ]
    versions = RSEQC_GENEBODYCOVERAGE_SHARD.out.versions_rseqc  // [ process, tool, version ]
}
