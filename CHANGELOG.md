# seqeralabs/rustqc-benchmarks: Changelog

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.0.0/)
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## v1.0.0dev - [date]

Initial release of seqeralabs/rustqc-benchmarks, created with the [nf-core](https://nf-co.re/) template.

### `Added`

- Add Qualimap rnaseq upstream module with name-sorted BAM (via `SAMTOOLS_SORT_QUALIMAP`) to the benchmarking pipeline
- Add GTF2BED local module (`modules/local/gtf2bed/`, `bin/gtf2bed`) to auto-derive BED gene model from GTF annotation
- Add shared `ch_bed` channel used by all BED-dependent upstream RSeQC tools (read_distribution, inner_distance, junction_annotation, junction_saturation, infer_experiment, tin)
- Update all comparison report templates to reflect new module outputs

### `Changed`

- Full-size run: enable every upstream tool (TIN, junction saturation, inner distance, Qualimap, preseq, MultiQC) and compare the first five with RustQC (`Checks.FULL_SIZE_TOOLS`); record every tool's version (`pipeline_info/tool_versions.txt`) and fail on a version the RustQC docs do not claim (`tests/expected_tool_versions.yml`); trace the runtime, CPU and memory of every process (`bin/trace_report.py`); pin the RustQC image by digest (`rustqc_image` input of the Seqera workflow); key the cached results on the image and the tools' configuration, and the cached BAM on `conf/fullsize_align.config` only; sample 200,000 reads in RustQC's infer_experiment like RSeQC; support a single-end dataset (`--single_end`); add a full-size smoke job to the nf-test workflow

- Upstream RSeQC TIN runs in parallel: the BED is split by chromosome into `--tin_shards` shards (`subworkflows/local/tin_sharded`, `bin/tin_shards.py`; the full-size profile uses 8), the nf-core `RSEQC_TIN` module runs on each, and the shards are merged into the `tin.xls` and `summary.txt` of an unsharded run (byte-identical, `tests/rna/upstream/tin_sharded.nf.test`); the upstream TIN test runs through the same subworkflow

- Remove `bed` parameter — BED is always auto-derived from GTF via GTF2BED (no user-provided BED input)
- Make `--gtf` a required parameter (like `--bam`)
- Refactor workflow to share a single GUNZIP_GTF process across upstream and RustQC branches
- Refactor workflow to use unified `ch_bed` channel for all BED-dependent tools

### `Fixed`

### `Dependencies`

- Update all nf-core modules to the versions nf-core/rnaseq `dev` uses: samtools 1.25 (was 1.22.1), Subread featureCounts 2.1.1 (was 2.0.6), MultiQC 1.35. RSeQC 5.0.4, Qualimap 2.3, preseq 3.2.0, dupRadar 1.38.0 and Picard 3.5.0 are unchanged. Regenerate the samtools and featureCounts references; only the samtools stats `COV` section and the featureCounts version header change
- Follow the module interface changes: `SAMTOOLS_INDEX` emits `index`, `SAMTOOLS_SORT` and `SAMTOOLS_STATS` take `[meta, fasta, fai]`, and the Qualimap library protocol (`-p`) moves to `ext.args`, as in nf-core/rnaseq
- Tests: `RUSTQC_IMAGE` selects the RustQC image for every test, not only the split_bam and featureCounts `-M`/`-O` tests

### `Deprecated`
