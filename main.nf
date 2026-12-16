#!/usr/bin/env nextflow
/*
~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
    seqeralabs/rustqc-benchmarks
~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
    Github : https://github.com/seqeralabs/RustQC-benchmarks
----------------------------------------------------------------------------------------
*/

nextflow.enable.dsl = 2

/*
~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
    IMPORT WORKFLOWS
~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
*/

include { RUSTQC_BENCHMARKS } from './workflows/rustqc-benchmarks'
include { FULLSIZE          } from './workflows/fullsize'
include { BENCHMARK         } from './workflows/benchmark'
include { SAMTOOLS_INDEX    } from './modules/nf-core/samtools/index/main'
include { samplesheetToList } from 'plugin/nf-schema'

/*
~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
    RUN MAIN WORKFLOW
~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
*/

workflow {
    if (params.benchmark) {
        // Timed run for the published speed numbers (README "Benchmark mode")
        BENCHMARK()
    } else if (params.fullsize) {
        // Full-size run (tests/DATASETS.md#full-size-tier): FASTQ -> BAM -> RustQC and the
        // upstream tools -> comparison. Run on Seqera Platform before each RustQC release.
        FULLSIZE()
    } else {
        // Either --input (a samplesheet: one row per sample, assets/schema_input.json) or --bam
        // (one sample)
        if (!params.bam && !params.input) {
            error("--bam or --input is required (unless --fullsize is set)")
        }
        if (params.bam && params.input) {
            error("--bam and --input are alternatives, give one of them")
        }

        def gtf_file = file(params.gtf, checkIfExists: true)

        if (params.input) {
            // Samplesheet: sample, bam, bai (optional), single_end, strandedness. Samples without
            // an index get one from SAMTOOLS_INDEX.
            ch_samples = channel.fromList(samplesheetToList(params.input, "${projectDir}/assets/schema_input.json"))
                .map{ row ->
                    // an empty `bai` cell is left out of the row
                    def meta = row[0] + [ single_end: row[0].single_end ?: false, strandedness: row[0].strandedness ?: 'unstranded' ]
                    [ meta, row[1], row.size() > 2 ? row[2] : null ]
                }
                .branch{ _meta, _bam, bai ->
                    indexed: bai
                    unindexed: true
                }
            SAMTOOLS_INDEX(ch_samples.unindexed.map{ meta, bam, _bai -> [ meta, bam ] })
            ch_bam_bai = ch_samples.indexed.mix(
                ch_samples.unindexed
                    .map{ meta, bam, _bai -> [ meta, bam ] }
                    .join(SAMTOOLS_INDEX.out.index)
            )
        } else {
            //
            // Build input channels from params
            //
            def meta = [
                id:            params.sample_id ?: file(params.bam).baseName,
                single_end:    !params.paired,
                strandedness:  params.strandedness ?: 'unstranded',
            ]

            def bam_file = file(params.bam, checkIfExists: true)
            def bai_file = params.bai ? file(params.bai, checkIfExists: true) : null

            ch_bam = channel.value([ meta, bam_file ])

            //
            // Index the BAM if no BAI provided
            //
            if (bai_file) {
                ch_bam_bai = channel.value([ meta, bam_file, bai_file ])
            } else {
                SAMTOOLS_INDEX(ch_bam)
                ch_bam_bai = ch_bam
                    .combine(SAMTOOLS_INDEX.out.index.map{ _m, bai -> bai })
                    .map{ m, bam, bai -> [ m, bam, bai ] }
            }
        }

        RUSTQC_BENCHMARKS(ch_bam_bai, channel.value(gtf_file))
    }
}

/*
~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
    THE END
~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
*/
