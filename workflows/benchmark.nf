/*
~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
    BENCHMARK: one timed run of the traditional workflow and/or RustQC on one pinned BAM
~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
    `--benchmark` (README: "Benchmark mode"). Runs the tools the RustQC docs count in
    rna/benchmark-details.mdx, with the modules, containers and ext.args of the rest of this
    repository (conf/modules.config = nf-core/rnaseq's), and RustQC on the same files. Times,
    CPU and memory come from the Nextflow trace; bin/benchmark_report.py turns the traces of
    one or more runs (bin/benchmark.sh runs the A/B/B/A order) into the table.

    Counted (traditional): samtools index/idxstats/flagstat/stats, samtools sort -n (Qualimap),
    GTF -> BED, featureCounts (-g gene_biotype), RSeQC (infer_experiment, inner_distance,
    bam_stat, junction_annotation, junction_saturation, read_distribution, read_duplication,
    TIN), Qualimap rnaseq, dupRadar, preseq lc_extrap. Not run: MultiQC and the second
    (gene_id) featureCounts of the comparison workflow: the docs do not count them.
    Setup, never counted: the download, gunzip, and the index RustQC reads.
----------------------------------------------------------------------------------------
*/

include { softwareVersionsToYAML                 } from '../subworkflows/nf-core/utils_nfcore_pipeline'
include { BENCHMARK_FETCH                         } from '../modules/local/benchmark_fetch/main'
include { GTF2BED                                 } from '../modules/local/gtf2bed'
include { RUSTQC_RNA                              } from '../modules/local/rustqc_rna'
include { GUNZIP as GUNZIP_GTF                    } from '../modules/nf-core/gunzip/main'
include { DUPRADAR                                } from '../modules/nf-core/dupradar/main'
include { PRESEQ_LCEXTRAP                         } from '../modules/nf-core/preseq/lcextrap/main'
include { QUALIMAP_RNASEQ                         } from '../modules/nf-core/qualimap/rnaseq/main'
include { SUBREAD_FEATURECOUNTS                   } from '../modules/nf-core/subread/featurecounts/main'
include { RSEQC_BAMSTAT                           } from '../modules/nf-core/rseqc/bamstat/main'
include { RSEQC_INFEREXPERIMENT                   } from '../modules/nf-core/rseqc/inferexperiment/main'
include { RSEQC_READDUPLICATION                   } from '../modules/nf-core/rseqc/readduplication/main'
include { RSEQC_READDISTRIBUTION                  } from '../modules/nf-core/rseqc/readdistribution/main'
include { RSEQC_JUNCTIONANNOTATION                } from '../modules/nf-core/rseqc/junctionannotation/main'
include { RSEQC_JUNCTIONSATURATION                } from '../modules/nf-core/rseqc/junctionsaturation/main'
include { RSEQC_INNERDISTANCE                     } from '../modules/nf-core/rseqc/innerdistance/main'
include { RSEQC_TIN                               } from '../modules/nf-core/rseqc/tin/main'
include { SAMTOOLS_FLAGSTAT                       } from '../modules/nf-core/samtools/flagstat/main'
include { SAMTOOLS_IDXSTATS                       } from '../modules/nf-core/samtools/idxstats/main'
include { SAMTOOLS_INDEX as SAMTOOLS_INDEX_SETUP  } from '../modules/nf-core/samtools/index/main'
include { SAMTOOLS_INDEX as SAMTOOLS_INDEX_TRAD   } from '../modules/nf-core/samtools/index/main'
include { SAMTOOLS_SORT as SAMTOOLS_SORT_QUALIMAP } from '../modules/nf-core/samtools/sort/main'
include { SAMTOOLS_STATS                          } from '../modules/nf-core/samtools/stats/main'

workflow BENCHMARK {

    main:

    ch_versions = channel.empty()

    if (!(params.benchmark_arm in ['both', 'traditional', 'rustqc'])) {
        error("--benchmark_arm must be 'both', 'traditional' or 'rustqc' (got '${params.benchmark_arm}')")
    }
    if (!workflow.profile.tokenize(',').contains('benchmark')) {
        log.warn("Benchmark mode without -profile benchmark: tasks may run in parallel and share the machine, so the times are only good for a smoke test")
    }

    def meta = [
        id:           params.sample_id ?: 'benchmark',
        single_end:   !params.paired,
        strandedness: params.strandedness ?: 'unstranded',
    ]

    //
    // Inputs: local --bam/--gtf files (bin/benchmark.sh downloads and verifies them itself), or
    // the pinned downloads (md5-verified, fetched once)
    //
    if (!params.bam && params.benchmark_bam_url) {
        def bam_name = file(params.benchmark_bam_url).name
        def gtf_name = file(params.benchmark_gtf_url).name
        BENCHMARK_FETCH(channel.of(
            [ bam_name, params.benchmark_bam_url, params.benchmark_bam_md5 ],
            [ gtf_name, params.benchmark_gtf_url, params.benchmark_gtf_md5 ],
        ))
        ch_fetched = BENCHMARK_FETCH.out.file.toList().map { files ->
            [ files.find { f -> f.name == bam_name }, files.find { f -> f.name == gtf_name } ]
        }
        ch_bam_file = ch_fetched.map { bam, _gtf -> bam }
        ch_gtf      = ch_fetched.map { _bam, gtf -> gtf }
    } else {
        if (!params.bam || !params.gtf) {
            error("Benchmark mode needs -profile benchmark (pinned GM12878 inputs) or --bam and --gtf")
        }
        ch_bam_file = channel.value(file(params.bam, checkIfExists: true))
        ch_gtf      = channel.value(file(params.gtf, checkIfExists: true))
    }
    ch_bam = ch_bam_file.map { bam -> [ meta, bam ] }

    // The GTF as plain text for the tools that read it directly
    ch_gtf_by_type = ch_gtf.branch { gtf ->
        gzipped: gtf.name.endsWith('.gz')
        plain:   true
    }
    GUNZIP_GTF(ch_gtf_by_type.gzipped.map { gtf -> [ [:], gtf ] })
    ch_plain_gtf = ch_gtf_by_type.plain.map { gtf -> [ [:], gtf ] }
        .mix(GUNZIP_GTF.out.gunzip)
        .first()

    //
    // RustQC arm: all outputs in one pass. It reads the BAM with its index, like a pipeline
    // that already has the index (the index is setup here and not counted for RustQC).
    //
    if (params.benchmark_arm in ['both', 'rustqc']) {
        SAMTOOLS_INDEX_SETUP(ch_bam)
        ch_bam_bai_setup = ch_bam.join(SAMTOOLS_INDEX_SETUP.out.index).first()
        RUSTQC_RNA(ch_bam_bai_setup, ch_gtf)
        ch_versions = ch_versions.mix(RUSTQC_RNA.out.versions)
    }

    //
    // Traditional arm: the tools of nf-core/rnaseq the docs count
    //
    if (params.benchmark_arm in ['both', 'traditional']) {
        SAMTOOLS_INDEX_TRAD(ch_bam)
        ch_bam_bai = ch_bam.join(SAMTOOLS_INDEX_TRAD.out.index).first()

        SAMTOOLS_IDXSTATS(ch_bam_bai)
        SAMTOOLS_FLAGSTAT(ch_bam_bai)
        SAMTOOLS_STATS(ch_bam_bai, ch_bam.map { m, _bam -> [ m, [], [] ] })

        SAMTOOLS_SORT_QUALIMAP(ch_bam, channel.value([ [:], [], [] ]), '')
        QUALIMAP_RNASEQ(SAMTOOLS_SORT_QUALIMAP.out.bam, ch_plain_gtf)

        GTF2BED(ch_plain_gtf.map { _m, f -> f })
        ch_versions = ch_versions.mix(GTF2BED.out.versions)
        SUBREAD_FEATURECOUNTS(ch_bam.combine(ch_gtf))

        RSEQC_INFEREXPERIMENT(ch_bam_bai, GTF2BED.out.bed)
        RSEQC_INNERDISTANCE(ch_bam_bai, GTF2BED.out.bed)
        RSEQC_BAMSTAT(ch_bam_bai)
        RSEQC_JUNCTIONANNOTATION(ch_bam_bai, GTF2BED.out.bed)
        RSEQC_JUNCTIONSATURATION(ch_bam_bai, GTF2BED.out.bed)
        RSEQC_READDISTRIBUTION(ch_bam_bai, GTF2BED.out.bed)
        RSEQC_READDUPLICATION(ch_bam_bai)
        RSEQC_TIN(ch_bam_bai, GTF2BED.out.bed)

        DUPRADAR(ch_bam, ch_bam.combine(ch_gtf).map { m, _bam, gtf -> [ m, gtf ] })
        ch_versions = ch_versions.mix(DUPRADAR.out.versions)
        PRESEQ_LCEXTRAP(ch_bam)
    }

    //
    // Tool versions, as in the comparison workflow (pipeline_info/..._software_versions.yml)
    //
    softwareVersionsToYAML(ch_versions)
        .collectFile(
            storeDir: "${params.outdir}/pipeline_info",
            name:  'rustqc_benchmarks_software_versions.yml',
            sort: true,
            newLine: true
        )
}
