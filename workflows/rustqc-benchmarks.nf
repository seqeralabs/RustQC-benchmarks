/*
~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
    IMPORT MODULES / SUBWORKFLOWS / FUNCTIONS
~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
*/
include { paramsSummaryMap        } from 'plugin/nf-schema'
include { paramsSummaryMultiqc;
          softwareVersionsToYAML } from '../subworkflows/nf-core/utils_nfcore_pipeline'

// Local modules
include { GTF2BED                } from '../modules/local/gtf2bed'
include { RUSTQC_RNA             } from '../modules/local/rustqc_rna'
include { BAM_CHROM_SIZES        } from '../modules/local/chrom_sizes'
include { GTF_REPRESENTATIVE_BED } from '../modules/local/gtf_representative_bed'
include { RSEQC_READGC           } from '../modules/local/rseqc_readgc'
include { SPLIT_BAM_REGIONS      } from '../modules/local/split_bam_regions'

// nf-core modules
include { MULTIQC                                  } from '../modules/nf-core/multiqc/main'

// Local subworkflows
include { TIN_SHARDED            } from '../subworkflows/local/tin_sharded/main'
include { GENEBODY_SHARDED       } from '../subworkflows/local/genebody_sharded/main'

// nf-core modules: upstream reference tools
include { GUNZIP as GUNZIP_GTF                    } from '../modules/nf-core/gunzip/main'
include { DUPRADAR                                } from '../modules/nf-core/dupradar/main'
include { PRESEQ_LCEXTRAP                         } from '../modules/nf-core/preseq/lcextrap/main'
include { QUALIMAP_RNASEQ                         } from '../modules/nf-core/qualimap/rnaseq/main'
include { SUBREAD_FEATURECOUNTS                   } from '../modules/nf-core/subread/featurecounts/main'
include { SUBREAD_FEATURECOUNTS as SUBREAD_FEATURECOUNTS_GENEID } from '../modules/nf-core/subread/featurecounts/main'
include { RSEQC_BAMSTAT                           } from '../modules/nf-core/rseqc/bamstat/main'
include { RSEQC_INFEREXPERIMENT                   } from '../modules/nf-core/rseqc/inferexperiment/main'
include { RSEQC_READDUPLICATION                   } from '../modules/nf-core/rseqc/readduplication/main'
include { RSEQC_READDISTRIBUTION                  } from '../modules/nf-core/rseqc/readdistribution/main'
include { RSEQC_JUNCTIONANNOTATION                } from '../modules/nf-core/rseqc/junctionannotation/main'
include { RSEQC_JUNCTIONSATURATION                } from '../modules/nf-core/rseqc/junctionsaturation/main'
include { RSEQC_INNERDISTANCE                     } from '../modules/nf-core/rseqc/innerdistance/main'
include { BEDTOOLS_GENOMECOV as BEDTOOLS_GENOMECOV_COMBINED } from '../modules/nf-core/bedtools/genomecov/main'
include { BEDTOOLS_GENOMECOV as BEDTOOLS_GENOMECOV_FORWARD  } from '../modules/nf-core/bedtools/genomecov/main'
include { BEDTOOLS_GENOMECOV as BEDTOOLS_GENOMECOV_REVERSE  } from '../modules/nf-core/bedtools/genomecov/main'
include { UCSC_BEDCLIP as UCSC_BEDCLIP_COMBINED             } from '../modules/nf-core/ucsc/bedclip/main'
include { UCSC_BEDCLIP as UCSC_BEDCLIP_FORWARD              } from '../modules/nf-core/ucsc/bedclip/main'
include { UCSC_BEDCLIP as UCSC_BEDCLIP_REVERSE              } from '../modules/nf-core/ucsc/bedclip/main'
include { UCSC_BEDGRAPHTOBIGWIG as UCSC_BEDGRAPHTOBIGWIG_COMBINED } from '../modules/nf-core/ucsc/bedgraphtobigwig/main'
include { UCSC_BEDGRAPHTOBIGWIG as UCSC_BEDGRAPHTOBIGWIG_FORWARD  } from '../modules/nf-core/ucsc/bedgraphtobigwig/main'
include { UCSC_BEDGRAPHTOBIGWIG as UCSC_BEDGRAPHTOBIGWIG_REVERSE  } from '../modules/nf-core/ucsc/bedgraphtobigwig/main'
include { RSEQC_SPLITBAM                          } from '../modules/nf-core/rseqc/splitbam/main'
include { SAMTOOLS_FLAGSTAT                       } from '../modules/nf-core/samtools/flagstat/main'
include { SAMTOOLS_IDXSTATS                       } from '../modules/nf-core/samtools/idxstats/main'
include { SAMTOOLS_SORT as SAMTOOLS_SORT_QUALIMAP } from '../modules/nf-core/samtools/sort/main'
include { SAMTOOLS_STATS                          } from '../modules/nf-core/samtools/stats/main'

/*
~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
    RUN MAIN WORKFLOW
~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
*/

/*
 * Runs RustQC (and, with --run_upstream, the upstream reference tools) on one BAM.
 *
 * Called by main.nf with the BAM and GTF of --bam/--gtf, and by workflows/fullsize.nf with the
 * BAM it aligned (or restored from the cache).
 */
workflow RUSTQC_BENCHMARKS {

    take:
    ch_bam_bai  // value channel: [ meta, bam, bai ]
    ch_gtf      // value channel: annotation GTF (plain or .gz)

    main:

    ch_versions       = channel.empty()   // versions.yml files (local modules, dupRadar)
    ch_version_tuples = channel.empty()   // [ process, tool, version ] from the nf-core modules' `versions_*` outputs
    ch_multiqc_files  = channel.empty()
    ch_bam            = ch_bam_bai.map{ meta, bam, _bai -> [ meta, bam ] }
    ch_upstream_refs  = channel.empty()

    //
    // Annotation preparation shared by RustQC and the upstream tools (--run_upstream only):
    // plain GTF, the BED12 gene model that nf-core/rnaseq derives with GTF2BED, and the
    // split_bam region BED. RustQC gets the region BED so that split_bam runs on every dataset.
    //
    ch_plain_gtf = channel.empty()
    ch_bed       = channel.empty()
    ch_split_bed = channel.empty()
    if (params.run_upstream) {
        // Decompress GTF if gzipped (needed by Qualimap, GTF2BED and split_bam below)
        ch_gtf_by_type = ch_gtf.branch { gtf ->
            gzipped: gtf.name.endsWith('.gz')
            plain:   true
        }
        GUNZIP_GTF(ch_gtf_by_type.gzipped.map{ gtf -> [ [:], gtf ] })
        ch_plain_gtf = ch_gtf_by_type.plain.map{ gtf -> [ [:], gtf ] }
            .mix(GUNZIP_GTF.out.gunzip)  // tuple(meta, gtf)
            .first()

        // BED is always derived from GTF via GTF2BED
        GTF2BED(ch_plain_gtf.map{ _meta, f -> f })
        ch_bed = GTF2BED.out.bed
        ch_versions = ch_versions.mix(GTF2BED.out.versions)

        if (params.run_split_bam) {
            SPLIT_BAM_REGIONS(ch_plain_gtf.map{ _meta, f -> f }, ch_bed)
            ch_split_bed = SPLIT_BAM_REGIONS.out.bed
        }
    }

    //
    // MODULE: RustQC RNA (single-pass, all tools)
    //
    ch_rustqc_results = channel.empty()
    if (params.run_rustqc) {
        // The split_bam region BED travels in the index slot (modules/local/rustqc_rna.nf)
        ch_rustqc_in = params.run_upstream && params.run_split_bam
            ? ch_bam_bai.combine(ch_split_bed).map{ meta, bam, bai, bed -> [ meta, bam, [ bai, bed ].flatten() ] }
            : ch_bam_bai
        RUSTQC_RNA(
            ch_rustqc_in,
            ch_gtf,
        )
        ch_rustqc_results = RUSTQC_RNA.out.results
        ch_versions       = ch_versions.mix(RUSTQC_RNA.out.versions)
        ch_multiqc_files  = ch_multiqc_files.mix(RUSTQC_RNA.out.results.map{ _meta, dir -> dir })
    }

    //
    // MODULES: Upstream reference tools
    //
    if (params.run_upstream) {

        // Tools that only need BAM (no GTF/BED/BAI required)
        //

        // preseq: tuple(meta, bam) — coordinate-sorted BAM, same as nf-core/rnaseq
        PRESEQ_LCEXTRAP(ch_bam)

        // Tools that require BAM + BAI
        //

        // RSeQC tools needing BAM + BAI only
        RSEQC_BAMSTAT(ch_bam_bai)
        RSEQC_READDUPLICATION(ch_bam_bai)

        // samtools tools
        SAMTOOLS_FLAGSTAT(ch_bam_bai)
        SAMTOOLS_IDXSTATS(ch_bam_bai)

        // samtools stats: needs tuple(meta, bam, bai) + tuple(meta, fasta, fai) — fasta optional
        SAMTOOLS_STATS(ch_bam_bai, ch_bam.map{ meta, _bam -> [ meta, [], [] ] })

        // Tools that require GTF annotation
        //

        // featureCounts: tuple(meta, bams, annotation) — all in one tuple
        // Biotype-level grouping (-g gene_biotype) for biotype QC comparison
        SUBREAD_FEATURECOUNTS(ch_bam.combine(ch_gtf))
        // Per-gene grouping (-g gene_id) for gene-level count comparison with RustQC
        SUBREAD_FEATURECOUNTS_GENEID(ch_bam.combine(ch_gtf))

        // Qualimap: name-sort BAM, then run qualimap rnaseq
        // Mirrors nf-core/rnaseq: GUNZIP_GTF -> SAMTOOLS_SORT_QUALIMAP -> QUALIMAP_RNASEQ
        // (GUNZIP_GTF already handled above for all GTF consumers)
        SAMTOOLS_SORT_QUALIMAP(
            ch_bam,
            channel.value([ [:], [], [] ]),
            ''
        )
        QUALIMAP_RNASEQ(
            SAMTOOLS_SORT_QUALIMAP.out.bam,
            ch_plain_gtf
        )

        // dupRadar: tuple(meta, bam) + tuple(meta, gtf). The full-size run gives it the HI/name-
        // sorted BAM above, with `--autosort false` (conf/fullsize.config): Rsubread then writes
        // no temporary files (tests/DATASETS.md)
        ch_dupradar_bam = params.fullsize ? SAMTOOLS_SORT_QUALIMAP.out.bam : ch_bam
        DUPRADAR(ch_dupradar_bam, ch_dupradar_bam.combine(ch_gtf).map{ meta, _bam, gtf -> [ meta, gtf ] })
        ch_versions = ch_versions.mix(DUPRADAR.out.versions)

        // Tools that require BAI + BED gene model (ch_bed, derived from the GTF above)
        //
        RSEQC_INFEREXPERIMENT(ch_bam_bai, ch_bed)
        RSEQC_READDISTRIBUTION(ch_bam_bai, ch_bed)
        RSEQC_JUNCTIONANNOTATION(ch_bam_bai, ch_bed)
        RSEQC_JUNCTIONSATURATION(ch_bam_bai, ch_bed)
        // inner_distance needs read pairs: not run on a single-end BAM
        RSEQC_INNERDISTANCE(ch_bam_bai.filter{ meta, _bam, _bai -> !meta.single_end }, ch_bed)
        // tin.py is single-threaded and takes hours on a full-size BAM: run it on --tin_shards shards
        TIN_SHARDED(ch_bam_bai, ch_bed, params.tin_shards)

        //
        // Versions of every upstream tool. Mixed from each module's own `versions_*` output rather
        // than read from the `versions` topic: the topic only closes when the run ends, so
        // MultiQC and FULLSIZE_COMPARE, which need the versions, would wait for themselves
        //
        ch_version_tuples = ch_version_tuples
            .mix(GUNZIP_GTF.out.versions_gunzip)
            .mix(PRESEQ_LCEXTRAP.out.versions_preseq)
            .mix(RSEQC_BAMSTAT.out.versions_rseqc)
            .mix(RSEQC_READDUPLICATION.out.versions_rseqc)
            .mix(RSEQC_INFEREXPERIMENT.out.versions_rseqc)
            .mix(RSEQC_READDISTRIBUTION.out.versions_rseqc)
            .mix(RSEQC_JUNCTIONANNOTATION.out.versions_rseqc)
            .mix(RSEQC_JUNCTIONSATURATION.out.versions_rseqc)
            .mix(RSEQC_INNERDISTANCE.out.versions_rseqc)
            .mix(TIN_SHARDED.out.versions)
            .mix(SAMTOOLS_FLAGSTAT.out.versions_samtools)
            .mix(SAMTOOLS_IDXSTATS.out.versions_samtools)
            .mix(SAMTOOLS_STATS.out.versions_samtools)
            .mix(SAMTOOLS_SORT_QUALIMAP.out.versions_samtools)
            .mix(SUBREAD_FEATURECOUNTS.out.versions_subread)
            .mix(SUBREAD_FEATURECOUNTS_GENEID.out.versions_subread)
            .mix(QUALIMAP_RNASEQ.out.versions_qualimap)

        // geneBody_coverage.py profiles every BED12 entry; give it the transcripts RustQC profiles
        // (one representative transcript per gene), see bin/gtf_representative_bed.py
        GTF_REPRESENTATIVE_BED(ch_plain_gtf.map{ _meta, f -> f })
        // single-threaded and slow at full size: run on --genebody_shards shards of the BED (as TIN)
        GENEBODY_SHARDED(ch_bam_bai, GTF_REPRESENTATIVE_BED.out.bed, params.genebody_shards)
        RSEQC_READGC(ch_bam_bai)

        // split_bam: classify the alignments against the region BED that RustQC got
        if (params.run_split_bam) {
            RSEQC_SPLITBAM(ch_bam_bai, ch_split_bed.map{ bed -> [ [ id: 'split_bam_regions' ], bed ] })
        }

        // the versions of the RSeQC scripts above, as for the other tools
        ch_version_tuples = ch_version_tuples
            .mix(GENEBODY_SHARDED.out.versions)
            .mix(RSEQC_READGC.out.versions_rseqc)
        if (params.run_split_bam) {
            ch_version_tuples = ch_version_tuples.mix(RSEQC_SPLITBAM.out.versions_rseqc)
        }

        // bigWig: nf-core/rnaseq's chains (bedtools genomecov -> bedClip -> bedGraphToBigWig).
        // The strand tracks are made for every library, as RustQC's `--bigwig-tracks` can write
        // them for unstranded ones too; modules.config swaps the strands for reverse libraries.
        BAM_CHROM_SIZES(ch_bam_bai)
        ch_bam_scale = ch_bam.map{ meta, bam -> [ meta, bam, 1 ] }
        BEDTOOLS_GENOMECOV_COMBINED(ch_bam_scale, [], 'bedGraph', true)
        BEDTOOLS_GENOMECOV_FORWARD(ch_bam_scale, [], 'bedGraph', true)
        BEDTOOLS_GENOMECOV_REVERSE(ch_bam_scale, [], 'bedGraph', true)

        // The chrom.sizes of each sample is joined on meta, so that several samples stay in step
        ch_clip_combined = BEDTOOLS_GENOMECOV_COMBINED.out.genomecov.join(BAM_CHROM_SIZES.out.sizes)
            .multiMap{ meta, bg, sizes ->
                bedgraph: [ meta, bg ]
                sizes: sizes
            }
        UCSC_BEDCLIP_COMBINED(ch_clip_combined.bedgraph, ch_clip_combined.sizes)
        ch_clip_forward = BEDTOOLS_GENOMECOV_FORWARD.out.genomecov.join(BAM_CHROM_SIZES.out.sizes)
            .multiMap{ meta, bg, sizes ->
                bedgraph: [ meta, bg ]
                sizes: sizes
            }
        UCSC_BEDCLIP_FORWARD(ch_clip_forward.bedgraph, ch_clip_forward.sizes)
        ch_clip_reverse = BEDTOOLS_GENOMECOV_REVERSE.out.genomecov.join(BAM_CHROM_SIZES.out.sizes)
            .multiMap{ meta, bg, sizes ->
                bedgraph: [ meta, bg ]
                sizes: sizes
            }
        UCSC_BEDCLIP_REVERSE(ch_clip_reverse.bedgraph, ch_clip_reverse.sizes)
        // bedGraphToBigWig cannot write a track without coverage
        ch_tobw_combined = UCSC_BEDCLIP_COMBINED.out.bedgraph.filter{ _meta, bg -> bg.size() > 0 }.join(BAM_CHROM_SIZES.out.sizes)
            .multiMap{ meta, bg, sizes ->
                bedgraph: [ meta, bg ]
                sizes: sizes
            }
        UCSC_BEDGRAPHTOBIGWIG_COMBINED(ch_tobw_combined.bedgraph, ch_tobw_combined.sizes)
        ch_tobw_forward = UCSC_BEDCLIP_FORWARD.out.bedgraph.filter{ _meta, bg -> bg.size() > 0 }.join(BAM_CHROM_SIZES.out.sizes)
            .multiMap{ meta, bg, sizes ->
                bedgraph: [ meta, bg ]
                sizes: sizes
            }
        UCSC_BEDGRAPHTOBIGWIG_FORWARD(ch_tobw_forward.bedgraph, ch_tobw_forward.sizes)
        ch_tobw_reverse = UCSC_BEDCLIP_REVERSE.out.bedgraph.filter{ _meta, bg -> bg.size() > 0 }.join(BAM_CHROM_SIZES.out.sizes)
            .multiMap{ meta, bg, sizes ->
                bedgraph: [ meta, bg ]
                sizes: sizes
            }
        UCSC_BEDGRAPHTOBIGWIG_REVERSE(ch_tobw_reverse.bedgraph, ch_tobw_reverse.sizes)

        //
        // Collect upstream tool outputs for MultiQC
        //
        ch_multiqc_files = ch_multiqc_files.mix(PRESEQ_LCEXTRAP.out.lc_extrap.collect{ _meta, f -> f })
        ch_multiqc_files = ch_multiqc_files.mix(RSEQC_BAMSTAT.out.txt.collect{ _meta, f -> f })
        ch_multiqc_files = ch_multiqc_files.mix(RSEQC_READDUPLICATION.out.pos_xls.collect{ _meta, f -> f })
        ch_multiqc_files = ch_multiqc_files.mix(RSEQC_READDUPLICATION.out.seq_xls.collect{ _meta, f -> f })
        ch_multiqc_files = ch_multiqc_files.mix(SAMTOOLS_FLAGSTAT.out.flagstat.collect{ _meta, f -> f })
        ch_multiqc_files = ch_multiqc_files.mix(SAMTOOLS_IDXSTATS.out.idxstats.collect{ _meta, f -> f })
        ch_multiqc_files = ch_multiqc_files.mix(SAMTOOLS_STATS.out.stats.collect{ _meta, f -> f })
        ch_multiqc_files = ch_multiqc_files.mix(DUPRADAR.out.multiqc.collect{ _meta, f -> f })
        ch_multiqc_files = ch_multiqc_files.mix(SUBREAD_FEATURECOUNTS.out.summary.collect{ _meta, f -> f })
        ch_multiqc_files = ch_multiqc_files.mix(SUBREAD_FEATURECOUNTS_GENEID.out.summary.collect{ _meta, f -> f })
        ch_multiqc_files = ch_multiqc_files.mix(QUALIMAP_RNASEQ.out.results.collect{ _meta, f -> f })
        ch_multiqc_files = ch_multiqc_files.mix(RSEQC_INFEREXPERIMENT.out.txt.collect{ _meta, f -> f })
        ch_multiqc_files = ch_multiqc_files.mix(RSEQC_READDISTRIBUTION.out.txt.collect{ _meta, f -> f })
        ch_multiqc_files = ch_multiqc_files.mix(RSEQC_JUNCTIONANNOTATION.out.log.collect{ _meta, f -> f })
        ch_multiqc_files = ch_multiqc_files.mix(RSEQC_JUNCTIONSATURATION.out.rscript.collect{ _meta, f -> f })
        ch_multiqc_files = ch_multiqc_files.mix(RSEQC_INNERDISTANCE.out.freq.collect{ _meta, f -> f })

        //
        // Upstream outputs that the full-size comparison reads (tests/lib/checks: each tool's
        // `references`), as plain files. Their names are unique, so they can be staged flat.
        //
        ch_upstream_refs = channel.empty()
            .mix(DUPRADAR.out.dupmatrix)
            .mix(DUPRADAR.out.intercept_slope)
            .mix(SUBREAD_FEATURECOUNTS_GENEID.out.counts)
            .mix(SUBREAD_FEATURECOUNTS_GENEID.out.summary)
            .mix(RSEQC_BAMSTAT.out.txt)
            .mix(RSEQC_INFEREXPERIMENT.out.txt)
            .mix(RSEQC_READDISTRIBUTION.out.txt)
            .mix(RSEQC_READDUPLICATION.out.pos_xls)
            .mix(RSEQC_READDUPLICATION.out.seq_xls)
            .mix(RSEQC_JUNCTIONANNOTATION.out.bed)
            .mix(RSEQC_JUNCTIONANNOTATION.out.xls)
            .mix(SAMTOOLS_FLAGSTAT.out.flagstat)
            .mix(SAMTOOLS_IDXSTATS.out.idxstats)
            .mix(SAMTOOLS_STATS.out.stats)
            .mix(TIN_SHARDED.out.txt)
            .mix(TIN_SHARDED.out.xls)
            .mix(RSEQC_INNERDISTANCE.out.distance)
            .mix(RSEQC_INNERDISTANCE.out.freq)
            .mix(RSEQC_JUNCTIONSATURATION.out.rscript)
            .mix(PRESEQ_LCEXTRAP.out.lc_extrap)
            .mix(QUALIMAP_RNASEQ.out.results)   // a directory, named after the sample
            .mix(GENEBODY_SHARDED.out.txt)
            .mix(RSEQC_READGC.out.xls)
            .mix(UCSC_BEDCLIP_COMBINED.out.bedgraph)
            .mix(UCSC_BEDCLIP_FORWARD.out.bedgraph)
            .mix(UCSC_BEDCLIP_REVERSE.out.bedgraph)
            .mix(params.run_split_bam ? RSEQC_SPLITBAM.out.txt : channel.empty())
            .mix(params.run_split_bam ? ch_split_bed.map{ bed -> [ [:], bed ] } : channel.empty())
            .map{ _meta, f -> f }
    }

    //
    // Collate and save software versions
    //
    // The nf-core modules' [ process, tool, version ] tuples, as the versions.yml entries of the
    // other modules (same as nf-core/rnaseq's collation of the `versions` topic)
    ch_tuple_versions_yaml = ch_version_tuples
        .map{ process, tool, version -> [ process[process.lastIndexOf(':')+1..-1], "  ${tool}: ${version}" ] }
        .groupTuple(by: 0)
        .map{ process, tool_versions -> "${process}:\n${tool_versions.unique().sort().join('\n')}".toString() }

    ch_collated_versions = softwareVersionsToYAML(ch_versions)
        .mix(ch_tuple_versions_yaml)
        .collectFile(
            storeDir: "${params.outdir}/pipeline_info",
            name:  'rustqc_benchmarks_software_versions.yml',
            sort: true,
            newLine: true
        )

    //
    // MODULE: MultiQC
    //
    ch_multiqc_config        = channel.fromPath("$projectDir/assets/multiqc_config.yml", checkIfExists: true)
    ch_multiqc_custom_config = params.multiqc_config ? channel.fromPath(params.multiqc_config) : channel.empty()
    ch_multiqc_logo          = params.multiqc_logo   ? channel.fromPath(params.multiqc_logo)   : channel.empty()

    ch_workflow_summary = channel.value(
        paramsSummaryMultiqc(
            paramsSummaryMap(workflow, parameters_schema: "nextflow_schema.json")
        )
    ).collectFile(name: 'workflow_summary_mqc.yaml')

    ch_multiqc_files = ch_multiqc_files
        .mix(ch_collated_versions)
        .mix(ch_workflow_summary)

    ch_multiqc_input = Channel.of( [id: 'multiqc'] )
        .combine( ch_multiqc_files.collect().map{ [it] } )
        .combine( ch_multiqc_config.mix(ch_multiqc_custom_config).collect().map{ [it] }.ifEmpty([[]] ) )
        .combine( ch_multiqc_logo.collect().map{ [it] }.ifEmpty([[]] ) )
        .map { mqc_meta, files, configs, logo ->
            [ mqc_meta, files, configs, logo, [], [] ]
        }
    MULTIQC( ch_multiqc_input )

    //
    // Every tool and version, one row each, with MultiQC's: pipeline_info/tool_versions.txt, read by
    // the full-size comparison (tests/lib/checks/ToolVersions.groovy) and shown in its report
    //
    ch_yaml_version_rows = ch_versions.flatMap{ versions_yml ->
        def doc = new org.yaml.snakeyaml.Yaml().load(versions_yml.text) as Map
        doc.collectMany{ process, tools -> (tools as Map).collect{ tool, version -> [ process as String, tool as String, version as String ] } }
    }
    ch_tool_versions = ch_version_tuples
        .mix(MULTIQC.out.versions)
        .mix(ch_yaml_version_rows)
        .map{ process, tool, version -> "${process}\t${tool}\t${version}".toString() }
        .unique()
        .collectFile(
            storeDir: "${params.outdir}/pipeline_info",
            name: 'tool_versions.txt',
            seed: "process\ttool\tversion",
            sort: true,
            newLine: true
        )

    emit:
    multiqc_report = MULTIQC.out.report
    versions       = ch_versions
    tool_versions  = ch_tool_versions    // file: process, tool, version of every task
    rustqc_results = ch_rustqc_results   // [ meta, rustqc/ ]
    upstream_refs  = ch_upstream_refs    // files (empty without --run_upstream)
}

/*
~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
    THE END
~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
*/
