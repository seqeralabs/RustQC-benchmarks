# Dataset-driven tests

The per-tool tests under `tests/rna/rustqc/` all run on one hard-coded dataset. The tests
described here read their inputs from a manifest instead, `tests/datasets.yml`, so adding a
dataset means adding a manifest entry and its upstream references, not copying test files.

Two test files are generated from the manifest, one test per dataset each:

- **Dataset matrix** (`tests/rna/matrix/matrix.nf.test`, tag `matrix`): RustQC runs once and
  every converted tool is crosschecked against the dataset's upstream references; a small
  per-tool view is snapshotted.
- **Release regression** (`tests/rna/regression/release.nf.test`, tag `release_regression`):
  the current RustQC and its last release run on the same input and their outputs are
  compared file by file. This covers RustQC where there is no upstream reference.
- **Option coverage** (`tests/rna/rustqc/options/*.nf.test`, tags `options` and `option_*`):
  RustQC runs several times with different command-line options and the runs are compared with
  each other ([below](#option-coverage)).

The per-tool tests stay until every tool has moved to the shared checks library
([below](#shared-checks-library)).

```
tests/
├── datasets.yml                    # the dataset manifest
├── fetch_testdata.py               # download the manifest inputs (CI cache, offline runs)
├── lib/
│   ├── CompareUtils.groovy         # unqualified alias of checks.CompareUtils
│   ├── ExactCompare.groovy         # exact-comparison helpers (alias of checks.ExactCompare)
│   ├── datasets/                   # package `datasets`: Datasets (manifest loader), Dataset
│   └── checks/                     # package `checks`: one ToolCheck per tool, Checks, Run,
│                                   #   CompareUtils, ReleaseRegression, Refgen
├── rna/
│   ├── matrix/matrix.nf.test       # one test per dataset: crosschecks + small snapshot
│   ├── regression/release.nf.test  # one test per dataset: current vs last released RustQC
│   ├── rustqc/options/             # option coverage: --tools, --flat-output, -c, several BAMs, biotype
│   └── refgen/references.nf.test   # upstream references per dataset (only with RUSTQC_REFGEN)
└── workflows/rustqc_release_regression.nf   # test-only workflow: RUSTQC_RNA twice
    workflows/rustqc_options.nf              # test-only process: one `rustqc rna` run per option set
snapshots/rna/<dataset id>/         # upstream references of each dataset (small: the original one)
```

## Datasets

All inputs come from [nf-core/test-datasets](https://github.com/nf-core/test-datasets), by URL
at a pinned commit SHA (the `sources:` block of the manifest), so their bytes cannot change
under a test. Each input also records its md5.

| Dataset                   | Set   | Source (nf-core/test-datasets)                                                                                 | Data                                                                    | Layout / strand      | BAM / GTF       |
| ------------------------- | ----- | -------------------------------------------------------------------------------------------------------------- | ----------------------------------------------------------------------- | -------------------- | --------------- |
| `hs_chr6_pe_rev`          | small | `modules`: `homo_sapiens/illumina/bam/test.rna.paired_end.sorted.chr6.bam`; GTF in-repo (`chr6.gtf.gz`)        | Human GRCh37 chr6, Picard duplicate-marked (the original small dataset) | PE / reverse         | 3.8 MB / 1.9 MB |
| `hs_chr22_pe_fwd`         | small | `modules`: `homo_sapiens/illumina/bam/test.rna.paired_end.sorted.bam`, `homo_sapiens/genome/genome.gtf`        | Human GRCh38 chr22 40 kb slice (`chr22`), 6 genes, many multi-mappers   | PE 2x150 / forward   | 0.4 MB / 15 KB  |
| `hs_chrXsub_pe_unstr`     | small | `rnasplice`: `chrX_subset/testdata/ERR188383.Aligned.out.bam`, `chrX_subset/reference/genes_chrX.gtf`          | Human GRCh37 chrX slice (GEUVADIS), GTF without gene records            | PE 2x75 / unstranded | 0.5 MB / 1.0 MB |
| `sc_pe_rev`               | small | `modules`: `saccharomyces_cerevisiae/illumina/bam/test.paired_end.sorted.bam`, `genome_gfp.gtf`                | Yeast chr I + GFP transgene (nf-core/rnaseq test data)                  | PE / reverse         | 85 KB / 0.2 MB  |
| `sc_se_rev`               | small | `modules`: `saccharomyces_cerevisiae/illumina/bam/test.single_end.sorted.bam`, `genome_gfp.gtf`                | Yeast chr I + GFP transgene (nf-core/rnaseq test data)                  | SE / reverse         | 88 KB / 0.2 MB  |
| `hs_ribo_chr19_22_se_fwd` | small | `modules`: `homo_sapiens/riboseq_expression/price/` (`SRX11780885.chr19_22.ds50.bam`, chr19+22 pc GTF)         | Human GRCh38 Ribo-seq, 20-42 nt reads, 194 contigs in the header        | SE / forward         | 1.5 MB / 1.7 MB |
| `hs_chr22_edge_cases`     | small | Synthetic (`tests/create_edge_case_data.py`) on the nf-core chr22 `genome.fasta` and `genome.gtf`; BAM in-repo | 184 records of edge cases: [below](#edge-case-dataset)                  | PE 50 bp / reverse   | 6 KB / 15 KB    |
| `hs_chrX_pe_unstr`        | large | `rnasplice`: `testdata/ERR188383.Aligned.out.bam`, `reference/genes_chrX.gtf`                                  | Human GRCh37 full chrX (GEUVADIS), 100k records                         | PE 2x75 / unstranded | 6.4 MB / 26 MB  |
| `hs_ribo_chr20_se_fwd`    | large | `modules`: `homo_sapiens/riboseq_expression/aligned_reads/SRX11780887_chr20.bam`, Ensembl 111 chr20 GTF        | Human GRCh38 Ribo-seq, full chr20, 600k records (104k secondary)        | SE / forward         | 5.8 MB / 34 MB  |

Only `hs_chr6_pe_rev` is duplicate-marked, so the other datasets run with `--skip-dup-check`.
Strandedness was checked with RSeQC `infer_experiment.py` (the references hold its output).

Known differences between RustQC and the upstream tools on these datasets (each documented
where it is handled):

- **dupRadar intercept/slope**: RustQC fits the logistic curve with its own solver and R with
  `glm()`, so the values agree to ~2.6e-9 relative (1.3e-8 on the full-size sample), not to the last
  digit; `DupRadar` compares them at 1e-7 relative. With no read marked duplicate (every dataset but `hs_chr6_pe_rev`) the fit is
  degenerate: the true intercept is 0, R stops at ~2.9e-12 and RustQC at ~1e-10, so an upstream
  value below 1e-6 is compared at 1e-9 absolute instead (`ExactCompare.dupradarFitMatch`). The
  dupMatrix itself is byte-identical on every dataset with an upstream reference.
- **dupRadar on `hs_chr22_pe_fwd`**: upstream dupRadar exits with an error (6 genes), so the
  dataset marks `dupradar: upstream_error`.

The `small` set runs on every pull request. The `large` set runs on pushes to `main`, on
releases and in the `large` manual mode, never on pull requests
([CI](#ci)).

## Manifest

Each entry of `datasets:` in `tests/datasets.yml` has an `id` (also the nf-test tag `ds_<id>`),
a `set` (`small` or `large`, also a tag), its `inputs` (`bam`, `bai`, `gtf`), the RustQC `meta`
(`single_end`, `strandedness`) and params, the directory of its upstream `references`, a
per-tool `expect` map and axis `tags` (`pe`/`se`, the strandedness, the assembly, ...). The
header of the file documents every key.

An input can also have a `local` copy in the repository: it is used when the input is not
hosted in nf-core yet (today: the chr6 GTF), or for every input when `RUSTQC_TESTDATA=local` is
set. Outputs that echo the BAM name (featureCounts) are normalised to `references.bam_name`
before comparing, because the nf-core file name of `hs_chr6_pe_rev` differs from the
`test.bam` its references were generated from.

`expect:` sets what each tool's crosscheck means on that dataset (default `match`):

| `expect`         | Crosscheck                                                                    |
| ---------------- | ----------------------------------------------------------------------------- |
| `match`          | compare with the upstream reference                                           |
| `regression`     | no upstream comparison (no upstream equivalent, or a documented difference)   |
| `absent`         | RustQC must not write this tool's outputs (e.g. inner_distance on single-end) |
| `upstream_error` | the upstream tool fails on this input: no reference, nothing to compare       |

In the last two cases, and for `regression`, RustQC is still covered by the snapshot and by the
release regression.

## Running

```bash
# Every dataset-driven test of the small set
nf-test test tests/rna/matrix tests/rna/regression

# The large set (or both: RUSTQC_DATASET_SETS=all)
RUSTQC_DATASET_SETS=large nf-test test --tag large

# One dataset, or one axis of the matrix
nf-test test --tag ds_sc_se_rev
nf-test test --tag se          # every test of every single-end dataset

# Only some datasets / only some tools' crosschecks while iterating
RUSTQC_DATASETS=hs_chr6_pe_rev nf-test test tests/rna/matrix
RUSTQC_CHECK_TOOLS=bam_stat,flagstat nf-test test tests/rna/matrix

# Download the inputs once and reuse them (what CI does)
python3 tests/fetch_testdata.py --out ~/.cache/rustqc-testdata --sets all
RUSTQC_TESTDATA_DIR=~/.cache/rustqc-testdata nf-test test tests/rna/matrix

# Without containers: put a rustqc binary on PATH and drop the docker profile
PATH=/path/to/rustqc/dir:$PATH nf-test test --profile test tests/rna/matrix
```

Tests are generated in a Groovy loop over the manifest (`Datasets.ofClass('content').each { ds
-> test(ds.id) { ... } }`), checked with nf-test 0.9.5. `nf-test list` does not load `libDir`
and fails on these files with "unable to resolve class"; use `nf-test test --dry-run` to list
them.

| Variable                | Effect                                                                       |
| ----------------------- | ---------------------------------------------------------------------------- |
| `RUSTQC_DATASET_SETS`   | sets to generate tests for: `small` (default), `large`, `small,large`, `all` |
| `RUSTQC_DATASETS`       | only these dataset ids (comma-separated)                                     |
| `RUSTQC_CHECK_TOOLS`    | only crosscheck these tools                                                  |
| `RUSTQC_TESTDATA_DIR`   | directory of pre-downloaded inputs (see [Test data cache](#test-data-cache)) |
| `RUSTQC_TESTDATA=local` | use the in-repository `local` copies                                         |
| `RUSTQC_BASELINE_IMAGE` | release-regression baseline image                                            |
| `RUSTQC_REFGEN`         | generate the upstream-reference tests                                        |

## Shared checks library

`tests/lib/checks/` holds the assertions that used to live in the `then` blocks of
`tests/rna/rustqc/<tool>.nf.test`, one `ToolCheck` subclass per tool:

- `crosscheck(run)`: compare RustQC with the dataset's upstream reference
- `regressionView(run)`: a small deterministic view for `snapshot()`: full text of small files,
  md5 + row count for large tables, so the matrix snapshot stays a few KB per dataset
- `references`: the reference files `crosscheck` reads, and where the pipeline publishes the
  upstream output each one is copied from (used to generate references)

`Checks.crosscheck(ds, outDir)` runs every registered tool, honouring `expect:`, and reports
all failing tools together. Converted so far: `bam_stat`, `infer_experiment`, `flagstat`,
`idxstats`, `samtools_stats`, `featurecounts_geneid`, `read_distribution`, `read_duplication`,
`junction_annotation` (BED and XLS), `dupradar`, `bigwig`, `gene_body_coverage`, `read_gc`,
`split_bam`, `tin`, `inner_distance`, `qualimap` and `preseq`. Still only in the per-tool tests:
`featurecounts` (biotypes) and `junction_saturation`. To convert one, move its assertions into a new
`ToolCheck` subclass, register it in `Checks.TOOLS`, take its upstream process out of the skip list in
`tests/rna/refgen/refgen.config`, and regenerate the references of every dataset
([Upstream references](#upstream-references)).

## bigWig, geneBody_coverage, read_GC and split_bam

The pipeline (`--run_upstream`) runs the upstream side of four more comparisons, and the checks
library compares RustQC with them on every dataset:

| Check                | Upstream, as the pipeline runs it                                                                                                                                                                                         | Comparison                                                                                                                                                                                                                                                                                                                |
| -------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `bigwig`             | nf-core `bedtools/genomecov` 2.31.1, `ucsc/bedclip`, `ucsc/bedgraphtobigwig`: nf-core/rnaseq's three chains (combined `-split -bg`; forward and reverse `-split -du -strand +/-`, swapped for a reverse-stranded library) | RustQC's bigWig files are decoded to bedGraph (`bigWigToBedGraph`) and compared with the clipped bedGraph, exactly. A strand track RustQC does not write must have an empty reference                                                                                                                                     |
| `gene_body_coverage` | RSeQC 5.0.4 `geneBody_coverage.py` (local module `RSEQC_GENEBODYCOVERAGE`, no nf-core module), defaults                                                                                                                   | Identical table. RustQC profiles one transcript per gene (most exonic bases), so the BED12 is made from the GTF by `bin/gtf_representative_bed.py` with the same choice                                                                                                                                                   |
| `read_gc`            | RSeQC 5.0.4 `read_GC.py` (local module `RSEQC_READGC`), default MAPQ 30                                                                                                                                                   | Identical rows after sorting both by GC%: `read_GC.py` writes Python dictionary order, RustQC ascending order                                                                                                                                                                                                             |
| `split_bam`          | nf-core `rseqc/splitbam` (patched to keep stdout)                                                                                                                                                                         | Identical counts file, on the region BED the pipeline makes (`SPLIT_BAM_REGIONS`): the transcripts of rRNA genes of the GTF, or every transcript if it has none. RustQC and `split_bam.py` get the same BED; it is also a reference file (`rseqc/split_bam/split_bam_regions.bed`) that the matrix test stages for RustQC |

bigWig runs unscaled (`-scale` 1), as RustQC's default; nf-core/rnaseq scales by the library size.
The strand tracks are made for unstranded libraries too (genome strands). geneBody_coverage.py is single-threaded
and walks the BED one transcript at a time, so the pipeline runs it on `--genebody_shards` shards of the BED
(8 at full size) and merges them (`subworkflows/local/genebody_sharded`, `bin/genebody_shards.py`): the
coverage per percentile is a sum over transcripts, so the shards' rows add up exactly, and the merge
reproduces the type of each sum (`123` or `123.0`) and the `.r` script; `tests/rna/upstream/genebody_sharded.nf.test`
checks the sharded files byte for byte against an unsharded run.

## Edge-case dataset

`hs_chr22_edge_cases` is a synthetic BAM, written by `tests/create_edge_case_data.py` (standard
library only, fixed seed) from the nf-core 40 kb chr22 `genome.fasta` and the 6-gene `genome.gtf`
that `hs_chr22_pe_fwd` uses, and sorted/indexed by `tests/create_edge_case_data.sh` (needs
samtools; the committed BAM is `test-data/rna/edge_cases/edge_cases.bam`). It exists because the
other datasets are clean STAR output without the records where tools disagree. It has 184 records:

| Case                       | Records                                                                                          |
| -------------------------- | ------------------------------------------------------------------------------------------------ |
| supplementary + SA         | 3 proper pairs whose read 2 has an SA tag and a supplementary record; 1 improper read 1 with SA  |
| secondary                  | 3 pairs with a secondary alignment each (0x100, MAPQ 3)                                          |
| QC-fail, duplicate         | 3 pairs with 0x200; 6 pairs flagged 0x400, 3 unmarked copies of another pair                     |
| unmapped                   | 3 pairs with one mate unmapped and placed at the other; 4 pairs unmapped and unplaced (`*`)      |
| no qualities               | 4 mapped proper pairs with `QUAL` = `*`                                                          |
| `=` / `X` CIGAR            | 5 pairs (one spliced with `=` and `N`)                                                           |
| spliced, indels, soft clip | known junctions (exons 1-2 and 3-4 of gene 1), 2 novel junctions, insertion, deletion, soft clip |
| MAPQ, base quality         | low-MAPQ pairs (0 and 3), a read with a run of Q8 bases                                          |

`edge_cases_pos0.sam` (same generator, `--pos0`) holds a mapped record at POS 0, which only
exists in SAM text; it is checked by `tests/rna/rustqc/sam_pos0.nf.test` against samtools
flagstat of the SAM (`snapshots/rna/edge_cases_pos0/pos0.flagstat`).

The matrix test crosschecks every converted tool on the BAM against the upstream tools. Where
RustQC differs until a pending RustQC pull request is merged and the `:dev` image rebuilt, the
tool is marked `expect: {<tool>: regression}` in `tests/datasets.yml` with the PR number in a
comment; the sam_pos0 test has a `pending` flag in the same way. Nothing is pending today:
RustQC [#259](https://github.com/seqeralabs/RustQC/pull/259) (samtools stats on reads without
qualities), [#258](https://github.com/seqeralabs/RustQC/pull/258) (read_duplication with `=`/`X`
CIGARs) and [#262](https://github.com/seqeralabs/RustQC/pull/262) (a mapped SAM read at POS 0)
are in `:dev`.

Qualimap with supplementary reads (RustQC [#249](https://github.com/seqeralabs/RustQC/pull/249)) is not
compared yet: the harness has no Qualimap check.

## Input formats and samplesheet

- `tests/rna/rustqc/input_formats.nf.test` (tag `input_formats`) turns the `hs_chr22_pe_fwd` BAM
  into a CRAM 3.0, a CRAM 3.1 and a SAM with samtools (`tests/workflows/rustqc_input_formats.nf`;
  the BAM first goes through `samtools calmd`, so that it has the NM/MD tags RustQC regenerates for
  CRAM) and runs `RUSTQC_RNA` on all four with the same sample name. `checks.InputFormats` then
  requires every output file to be identical to the BAM run's, except plots, `CITATIONS.md`,
  version/command lines and the input file name. `RUSTQC_RNA` takes a CRAM with its index and the
  reference FASTA (+ `.fai`) in the index slot: it adds `--reference` for a `*.fa`/`.fasta`/`.fna`
  file and `--split-bam-bed` for a `*.bed`.
- `tests/rna/multisample.nf.test` runs the pipeline with `--input` (a samplesheet with `sample`,
  `bam`, `bai`, `single_end`, `strandedness`; an empty `bai` is indexed by the pipeline) on two
  datasets, one single-end and without an index, and checks both samples' outputs against their
  references. `--bam` still runs one sample.

## Release regression

Where there is no upstream reference (an upstream tool that fails on an input, or a tool with
no upstream equivalent), RustQC is checked against **its own last release** instead.
`tests/rna/regression/release.nf.test` runs `RUSTQC_RNA` twice per dataset with identical inputs
and arguments: once with the current image (`params.rustqc_image`,
`ghcr.io/seqeralabs/rustqc:dev` by default) and once with `release_regression.baseline_image`
from `tests/datasets.yml` (override with `RUSTQC_BASELINE_IMAGE`). It then compares the two
`rustqc/` trees:

- every file exactly, except plots (`*.png`, `*.svg`, `*.pdf`) and `CITATIONS.md`, and after
  dropping version/command-line header lines (featureCounts `# Program:`, the samtools stats
  header) and the Qualimap report's run timestamps. Qualimap junction motifs with equal
  percentages are compared as a set, because the baseline release (v0.2.1) lists them in a random
  order; RustQC now sorts them by name (RustQC #204), so this can go once a release containing
  that fix is the baseline. The exclusions are listed in `tests/lib/checks/ReleaseRegression.groovy`;
- a file the baseline writes but the current run does not fails; a new file is only reported;
- intentional changes since the release go in `release_regression.accepted_differences`
  (`{path: <glob under rustqc/>, reason: ..., datasets: [optional ids]}`): reported, not failed.
  An entry says which change it accepts, so the file still fails on any other (see
  [Narrowed accepted differences](#narrowed-accepted-differences)).

It is tagged `release_regression` (not `regression`, which is the snapshot suite and needs no
extra image) and needs a container engine for the two images. Without one, run it on two local
binaries (release binaries are on the RustQC GitHub releases page):

```bash
RUSTQC_BASELINE_BIN=/path/to/v0.2.1/rustqc RUSTQC_CURRENT_BIN=/path/to/new/rustqc \
    nf-test test --profile test --tag release_regression
```

The test fails if both runs used the same binary (identical `RustQC vX (commit, built ...)`
banners), so it cannot pass by comparing a build with itself.

**After each RustQC release:** set `baseline_image` to the new tag (list tags with
`gh api /orgs/seqeralabs/packages/container/rustqc/versions`) and empty `accepted_differences`.

## Thread count and dupRadar sanity

Two RustQC-only checks run on every dataset of the selected sets, with nothing snapshotted and no
upstream reference needed.

**`--threads`** (`tests/rna/matrix/threads.nf.test`, tag `threads`): RustQC promises the same output
at any thread count. `RUSTQC_RNA` runs at `--threads 1` and `--threads 4`
(`tests/workflows/rustqc_threads.nf`, CPUs set in `tests/rna/matrix/threads.config`) and
`checks.ThreadsIdentical` asserts that every file of the two output trees is identical, plots and
bigWigs included. Two things are normalised, both found by diffing runs at 1, 2, 4 and 8 threads on
every dataset (nothing else differed, not even between two runs at the same count):

- the featureCounts `# Program:` header line, which echoes the command line including `-t <threads>`
  when more than one thread is used;
- the Qualimap report's `Analysis date` and footer timestamps.

The check also fails if the two runs did not really use different thread counts (it reads the
`-t` flag back from the featureCounts header).

**dupRadar sanity** (`tests/rna/matrix/dupradar_sanity.nf.test`, tag `dupradar_sanity`):
`checks.DupRadarSanity` checks RustQC's `dupMatrix` and `intercept_slope` files from the output
alone. The rules follow dupRadar's `analyzeDuprates.r` and `duprateExpFit.r`: counts are
non-negative whole numbers; `dupsPerId = allCounts - filteredCounts`; `dupRate = dupsPerId /
allCounts` (`NA` at zero counts); `RPK = counts * 1000 / geneLength`; `RPKM` follows from `RPK`
with one whole-number total of fragments for the run; the intercept and slope are positive and finite (dupRadar returns exp of the
fitted coefficients). The tolerances are justified in the class comment, from RustQC runs of all
datasets.

### Narrowed accepted differences

An `accepted_differences` entry does not accept "anything in this file". It names the lines or
the kind of change it accepts, and every other change in the file still fails:

| key               | accepts                                                                                 |
| ----------------- | --------------------------------------------------------------------------------------- |
| `lines`           | lines matching one of these regexes (whole line; `{sample}` allowed), wherever they are |
| `sort_rows`       | the rows after the first line in a different order                                      |
| `sort_list_items` | `;`-lists in these tab-separated columns (1-based) with the items in another order      |
| `ignore_columns`  | different values in these columns (the other columns and the row count must match)      |
| `value_range`     | `[{column, min, max}]`: the current values of that column must lie in the range         |

Matching lines are dropped from both files before comparing, so every other line must be
identical and in the same place. Several entries for one file are combined. Use single quotes for
regexes in YAML, so that `\t` reaches the regex as a tab. An entry with none of these keys accepts
the whole file; none is left.

Each entry was checked by running `ghcr.io/seqeralabs/rustqc:dev` (c0ad3cc,
`sha256:4080334a981a41ac0d418c52130650fb17e7a7db97f7afb8946e60fda1f3ee1b`) and `:v0.2.1` with the
module's command on all nine datasets (small and large sets) and running `ReleaseRegression.compare`
on the two trees: every dataset passes, and the only differences are the accepted lines.
`ReleaseRegression.selfCheck` (called by the release test) is the negative test: for each narrowly
accepted file that differs, it appends a line no entry accepts to a copy of the current file, and
that file must fail. The TIN values (`ignore_columns: [5]`) are covered separately: `:dev` equals
`tin.py` 5.0.4 (the `rseqc` 5.0.4 conda package of the TIN module) on every transcript of
hs_chr22_edge_cases, hs_chr22_pe_fwd, hs_chrXsub_pe_unstr, sc_pe_rev and sc_se_rev, while v0.2.1
differs on 1, 1, 219, 8 and 0 of them.

## Option coverage

`tests/rna/rustqc/options/` tests the options of `rustqc rna` that the dataset-driven tests never
vary (docs: `usage/cli-reference`, `usage/configuration`). Each test runs `RUSTQC_OPTION_RUN`
(`tests/workflows/rustqc_options.nf`: one `rustqc rna` call with exactly the flags the test gives,
and its exit code and log as outputs) several times in one nf-test and compares the runs with each
other, so there is no snapshot and no upstream reference. Files are compared exactly (bigWig by
bytes); plots and `CITATIONS.md` only by name, and three kinds of lines that depend on how RustQC
was called, not on what it computed, are ignored (the featureCounts `# Program:...Command:` header,
the Qualimap report's date and the `pdf(...)` / `out_file =` lines of the R scripts, which hold the
output directory). The checks are in `tests/lib/checks/OptionCoverage.groovy`. Every expectation
was taken from a real run of `ghcr.io/seqeralabs/rustqc:dev` (c0ad3cc), not from the docs.

| Test (tag)                                     | Dataset                                                           | Asserts                                                                                                                                                                                                                                                                                                                                                                                    |
| ---------------------------------------------- | ----------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| `tools.nf.test` (`option_tools`)               | `hs_chr6_pe_rev`                                                  | `--tools featurecounts,flagstat,bam_stat`, `--tools samtools_stats,flagstat,idxstats` (no `--gtf`) and `--tools flagstat --tools idxstats` write exactly the selected tools' files, each identical to the full run's; `--tools nope` fails listing the valid names; `--tools featurecounts` without `--gtf` fails with `--gtf is required by: featurecounts`                               |
| `flat_output.nf.test` (`option_flat_output`)   | `hs_chr6_pe_rev`                                                  | `--flat-output` and `flat_output: true` in a config write the nested run's files under their bare names (no tool directory, Qualimap keeps its two image directories), with identical content                                                                                                                                                                                              |
| `config_file.nf.test` (`option_config`)        | `hs_chr6_pe_rev` with a `chr`-prefixed GTF                        | The prefixed GTF does not match the BAM: without a config RustQC stops with `Chromosome name mismatch`; with `-c` (`chromosome_mapping: {chr6: "6"}` and tin, qualimap, bigwig and preseq disabled) it succeeds, writes no output of the disabled tools and every other tool's output, and counts as the run on the original GTF (all files identical, except the chromosome-name columns) |
| `multi_input.nf.test` (`option_multi_input`)   | `hs_chr22_pe_fwd`, `hs_chr22_edge_cases`                          | Two BAMs in one run: each sample's files equal those of a single-BAM run (threads are split, results do not change), nothing extra; Qualimap is in `qualimap/<sample>.qualimap/`, also with `--flat-output`; `--sample-name` with two inputs fails with the documented message                                                                                                             |
| `biotype_attribute.nf.test` (`option_biotype`) | `hs_chr6_pe_rev` with a `custom_class` attribute added to the GTF | `--biotype-attribute custom_class` gives the same biotype counts under the `cls_` names (counts, MultiQC file, summary), the gene-level output is unchanged; an attribute not in the GTF gives a warning and no biotype files; `featurecounts.biotype_attribute` in a config acts like the flag, and the flag wins over the config                                                         |

The tests need a RustQC with `--tools`, `--flat-output` and `--config` (`:dev` today). Like the
release regression they run on a local binary when no container engine is available
(`RUSTQC_CURRENT_BIN=/path/to/rustqc nf-test test --profile test --tag options`).

## Upstream references

A dataset's references are the upstream tools' outputs on it, in `references.dir`, under the
names the checks read. They are generated, not written by hand:
`tests/rna/refgen/references.nf.test` runs the pipeline with `--run_upstream` (no RustQC) on
each dataset and `checks.Refgen` copies the outputs of every converted tool into place. An
upstream tool that fails is skipped and reported; mark it `upstream_error` in `expect:`. The
upstream tools no converted check reads yet (TIN, Qualimap, ...) are not run
(`tests/rna/refgen/refgen.config`).

The file generates no tests unless `RUSTQC_REFGEN` is set:

```bash
# Write into snapshots/rna/<id>/ in the working tree
RUSTQC_REFGEN=1 RUSTQC_DATASETS=sc_se_rev nf-test test --tag refgen
RUSTQC_REFGEN=1 RUSTQC_DATASET_SETS=all nf-test test --tag refgen   # every dataset
```

On GitHub, run the nf-test workflow manually with test mode `refgen` (optionally with
`datasets`): it uploads the references as the `upstream-references` artifact, laid out as in
the repository. Unpack it at the repository root and review the diff.

## Adding a dataset

1. Add an entry under `datasets:` in `tests/datasets.yml`: pinned nf-core URLs and the `md5` of
   each input, `set`, `meta` (check the strandedness with RSeQC `infer_experiment.py`),
   `references.dir: snapshots/rna/<id>`, `tags`. Keep `small` datasets to a few MB; anything
   slower goes in `large`.
2. Generate its references (`refgen` mode, above) and commit them. Set `expect:` for tools whose
   upstream run failed (`upstream_error`) or that RustQC does not write (`absent`).
3. Run `nf-test test --tag ds_<id> --update-snapshot` (with `RUSTQC_DATASET_SETS=large` for a
   large dataset). A crosscheck failure is a RustQC/upstream difference: fix RustQC, or document
   it next to an `expect: {<tool>: regression}` entry. Review the new snapshot entry and commit.

## CI

`.github/workflows/nf-test.yml` runs the tests:

| Event                        | Small set (all tests)                     | Large set    |
| ---------------------------- | ----------------------------------------- | ------------ |
| pull request                 | tests related to the change, all profiles | no           |
| push to `main`               | no (ran on the pull request)              | yes          |
| release                      | every test                                | yes          |
| manual (`workflow_dispatch`) | by `test_mode`                            | `large` mode |

Manual modes (`test_mode`): `all` (every small-set test), `regression`, `crosscheck`,
`upstream`, `matrix`, `release_regression` (each selects that tag), `large` (only the large
set) and `refgen` (generate upstream references, see above). The `datasets` input narrows the
dataset-driven tests to some dataset ids.

The conda jobs only run the `upstream` tests, because the RustQC module is container-only. The
manifest refuses the tags `upstream` and `refgen` (and the set names) as dataset tags, so a
dataset can never pull RustQC tests into those jobs.

### Test data cache

A `download-testdata` job downloads the inputs of each set that will run
(`tests/fetch_testdata.py`, md5-checked) into `.testdata/` and saves it with `actions/cache`,
keyed on the set, `TESTDATA_CACHE_VERSION` and the hash of `tests/datasets.yml`; on a cache hit
it downloads nothing. The test jobs restore the same key and set `RUSTQC_TESTDATA_DIR`, which
`Datasets` uses for every input whose copy is there with the manifest md5. Anything else falls
back to the nf-core URL, so a failed download job or a cache miss only makes the tests slower.

GitHub-hosted runners limit `actions/cache` to 10 GB per repository (older entries are evicted
first), which is enough for the manifest's inputs. A cache miss only costs the download.

## Full-size tier

One dataset, `hs_hcc1395_wts_fullsize` (set `fullsize`), checks RustQC at the size of a real
whole-transcriptome sample: the HCC1395 tumour RNA-seq of nf-core/oncoanalyser's full-size test
(60,810,068 read pairs of 2x100 bp, two 4.9 GB FASTQ files in the public bucket
`s3://ngi-igenomes/test-data/oncoanalyser/`, md5-pinned in `tests/datasets.yml`). It does not run in
nf-test and not on GitHub-hosted runners: it is a Nextflow run on **Seqera Platform**, launched
by hand before each RustQC release from `.github/workflows/fullsize-seqera.yml`
(`seqeralabs/action-tower-launch`, as the nf-core full-size tests do). That workflow never runs on
pull requests or forks and only in `seqeralabs/RustQC-benchmarks`.

`nextflow run . --fullsize -profile fullsize` (`workflows/fullsize.nf`):

```
FASTQ + Ensembl 111 GRCh38 + GTF
  -> STAR_GENOMEGENERATE (only without a cached index) -> STAR_ALIGN (two-pass) -> SAMTOOLS_SORT
  -> PICARD_MARKDUPLICATES -> SAMTOOLS_INDEX; RSEQC_INFEREXPERIMENT -> strandedness
     (subworkflows/local/align_markdup; the nf-core/rnaseq 3.28.0 arguments, conf/fullsize.config)
BAM -> RUSTQC_RNA and the upstream tools (workflows/rustqc-benchmarks.nf, --run_upstream)
    -> BIGWIG_TO_BEDGRAPH: RustQC's bigWig tracks decoded to bedGraph (UCSC bigWigToBedGraph, the
       groovy image of FULLSIZE_COMPARE has no UCSC tools; checks.CompareUtils reads them from
       RUSTQC_BIGWIG_BEDGRAPH_DIR instead of decoding)
    -> FULLSIZE_COMPARE: the checks library of the nf-test suites (tests/lib/checks) on RustQC's
       output against the upstream outputs of the same run, as a report
    -> FULLSIZE_VERDICT: fails the run if the report is not PASS
```

Results, under `--outdir`: `report/comparison.md` and `comparison.json` (PASS/FAIL per tool, the
`expect:` of the dataset applies), `report/<tool>.txt` (the differences of a failing tool), then
`rustqc/`, the upstream tools' directories and `picard/`, `star/` logs. The run fails on Platform
when the comparison fails; the workflow's job summary links to the run and the report.
Every upstream tool runs and is compared, the slow ones too (TIN, Qualimap, inner distance,
junction saturation, preseq: `Checks.FULL_SIZE_TOOLS`, the same comparisons as their
`tests/rna/rustqc/*.nf.test` crosschecks; MultiQC runs but is not compared). geneBody_coverage runs on 8 shards like TIN, and bigWig is compared too. infer_experiment samples
all reads in both RustQC (its default) and RSeQC (`-s 2000000000`): capped at 200,000 on one side only,
the fractions differ in the third digit.

The report also records what the run was made of, so that a PASS is evidence of the release:

- the RustQC image, resolved to its digest by `fullsize-seqera.yml` (input `rustqc_image`, default
  the moving `:dev`);
- a tool-version table (`pipeline_info/tool_versions.txt`: every process, tool and version). The
  run fails (`VERSION_MISMATCH`) when an upstream tool ran at a version other than the one
  `tests/expected_tool_versions.yml` lists (the versions the RustQC docs claim; CI also checks the
  modules' conda pins, `tests/check_tool_versions.py`);
- per-process runtime, CPU and peak memory from Nextflow's trace
  (`pipeline_info/execution_trace_<time>.txt`). The trace is complete only after the run: run
  `python bin/trace_report.py <outdir>` on it to add the table to `report/comparison.md`
  (and `report/resources.md`).

The row order of tin.xls is not compared (`Run.sortRows`: the upstream order is a Perl hash order in
gtf2bed); every row and value is, and summary.txt is byte-identical. The R script line `n=min(...)` of junction
saturation is not compared (it follows from the random 5% sampling point). preseq is compared as numbers
within the dataset's `tolerances.preseq_rel` (`tests/datasets.yml`) when it sets one, else byte for byte.
Qualimap's coverage profiles are compared as
doubles and `inf` equals `∞` (RustQC #207 removed the Java number formatting on purpose); everything else is exact.

A single-end dataset sets `meta.single_end: true` in `tests/datasets.yml` (`--params-json` then
prints `single_end` and no `fastq_2`); inner_distance is not run on it.

**Invalid upstream reference.** Before RustQC is compared with an upstream dupRadar dupMatrix
(here and in the nf-test crosscheck, via `ToolCheck.validateReferences`), the matrix is checked
on its own: on every row `allCounts <= allCountsMulti`, `filteredCounts <= filteredCountsMulti`,
`filteredCounts <= allCounts` and `filteredCountsMulti <= allCountsMulti`, and the total read
count implied by the columns (`RPK * 1e6 / RPKM`) is the same on every row, for the unique and the
multi columns alike (1e-9 relative; dupRadar's four featureCounts calls count the same BAM). A
matrix that fails is not compared: the tool is reported as `skipped (upstream reference invalid:
...)` in `comparison.md`, `status.txt` is `UPSTREAM_INVALID` and `FULLSIZE_VERDICT` fails the run,
saying that the reference, not RustQC, is at fault. Re-run the upstream tool (a Resume re-uses
its cached task). Why: the first full-size run (603a...) failed only on dupRadar's last column, by
a constant 0.28% on 29,447 genes. Re-running the same dupRadar call on the cached BAM five times
(115,004,940 records) gave a matrix byte-identical to RustQC's, and the run's own file was
impossible (ENSG00000112306: `allCounts` 211,412 > `allCountsMulti` 160,958; unique-read total
57,663,887 against 57,502,470 = records/2), as if Rsubread had processed part of the BAM twice in
that one run. It did not reproduce.
The four featureCounts passes of that task had reported four different totals (57,502,470 correct;
57,703,758; 57,663,887; 57,595,236) on the same BAM, so Rsubread's temporary pairer files, which
land in the task work dir (a Fusion/S3 mount), are the suspect. On Platform `/tmp` and the `scratch` directory
are on Fusion too: a run with `tmpDir = tempdir()` and a run with `scratch = true` plus
`--tmp_dir /tmp/...` both still wrote them under `.fusion/tmp/`, and both gave wrong totals. So
the full-size run now gives dupRadar a BAM sorted by HI tag, then read name
(`samtools sort -t HI -n`, `SAMTOOLS_SORT_QUALIMAP`), with `--autosort false` (an option of the nf-core
dupradar module since nf-core/modules#14090): Rsubread then pairs records
as they come and writes no temporary files at all. A plain `sort -n` would mispair STAR's
multi-mappers (R1 hit 1, R1 hit 2, R2 hit 1, ...); with `-t HI -n` the dupMatrix is byte-identical
to the coordinate-sorted run off Fusion. dupRadar takes about 14 minutes instead of 3. The
consistency check stays as a safety net.

### Caching

- **Work directory**: `s3://<bucket>/rustqc-benchmarks/work/fullsize-<revision>`. Use the run's
  Resume button on Platform to continue a failed run; nothing is shared between revisions.
- **STAR index** (`--star_index_dir`) and **aligned BAM** (`--bam_dir`) are published to S3 under
  keys made of `FULLSIZE_CACHE_VERSION`, a hash of the inputs (`tests/fetch_testdata.py --fingerprint`)
  and a hash of the alignment code, so they are rebuilt only when those change.
  A run finding the BAM does not align at all (weeks without changes to the inputs or the
  alignment only re-run RustQC and the upstream tools); one finding only the index skips
  `STAR_GENOMEGENERATE`. Bump `FULLSIZE_CACHE_VERSION` in the workflow to start over.

### What Seqera Platform must provide

Repository secrets and variables of `seqeralabs/RustQC-benchmarks`:

| Name                 | Kind     | What                                                                        |
| -------------------- | -------- | --------------------------------------------------------------------------- |
| `TOWER_ACCESS_TOKEN` | secret   | Platform access token of the user or bot that launches                      |
| `TOWER_WORKSPACE_ID` | variable | numeric ID of the workspace                                                 |
| `TOWER_COMPUTE_ENV`  | variable | ID (or name) of the compute environment                                     |
| `AWS_S3_BUCKET`      | variable | bucket (name only) for work, cache and results, prefix `rustqc-benchmarks/` |

The compute environment (AWS Batch, with the Platform's AWS credentials; the head job reads the
cache directories, so it needs S3 read access to the bucket and the public `ngi-igenomes` bucket)
must offer: **16 CPUs and 64 GB RAM per task** (STAR index ~32 GB peak, two-pass alignment and
sorting; `fullsize_max_*` params cap the requests), roughly **500 GB of scratch** (FASTQ 10 GB,
unsorted, sorted and marked BAMs ~40 GB each, genome index ~30 GB, upstream tool temporaries;
Fusion with NVMe instances or an autoexpanding volume), Docker with access to docker.io,
quay.io and ghcr.io, and no spot reclaim for the alignment (or retries via Resume). Expect about
10 CPU-hours for a first run (index, alignment, tools) and a few hours when the BAM is cached;
the resources in `conf/fullsize.config` are estimates to tune after the first run.

### Smoke test

The `fullsize-smoke` job of `.github/workflows/nf-test.yml` runs it on every pull request
(Nextflow 26.04.7, docker) and prints the report, the version table and the resource table in the
job summary.

`hs_chr22_wts_smoke` runs the same pipeline on a 40 kb chr22 slice in a few minutes, e.g. with
the conda profile (RustQC then comes from the PATH: the module is container-only):

```bash
python tests/fetch_testdata.py --params-json hs_chr22_wts_smoke > params.json
nextflow run . --fullsize -profile conda,fullsize -params-file params.json --outdir smoke-out \
    --fullsize_max_cpus 4 --fullsize_max_memory 12.GB --fullsize_max_time 4.h
```

## Notes on the TIN, inner_distance, Qualimap and preseq checks

- `tin`: summary.txt byte for byte (or, with `tolerances.tin_rel`, its numbers within that relative
  tolerance: tin.py writes `numpy.mean`, which sums pairwise); tin.xls compared with its rows sorted (the
  upstream row order is a Perl hash order in gtf2bed).
- `inner_distance`: byte for byte on paired-end datasets. On single-end datasets the pipeline does not run
  RSeQC; RustQC writes empty results, so they are `expect: regression`.
- `qualimap`: `rnaseq_qc_results.txt` and every file of `raw_data_qualimapReport/` (the set of files must be
  the same). Numbers are compared as doubles and `inf` equals `∞`, because RustQC #207 removed Qualimap's
  Java number formatting on purpose; tied junction motifs are compared as sets (RustQC #204).
- `preseq`: byte for byte (same seed and Mersenne Twister stream). Marked `regression` with an UNEXPLAINED
  comment in `tests/datasets.yml` where RustQC and preseq 3.2.0 differ beyond the last digits.
