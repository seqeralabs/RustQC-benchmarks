# RustQC browser example data

The example on RustQC's [Run in your browser](https://seqeralabs.github.io/RustQC/run/) page. The page downloads these files from this branch, pinned by commit.

| File | What it is |
| --- | --- |
| `example.bam`, `example.bam.bai` | 400,000 reads: a 10% sample of the read pairs on chr1:1-30,000,000 of GM12878_REP1 from the nf-core/rnaseq full-size test (STAR, Picard MarkDuplicates, GRCh37). Paired-end, reverse stranded. |
| `example.gtf.gz` | The iGenomes Ensembl GRCh37 `genes.gtf`, lines on chromosome 1 that end before 30,000,000 |
| `example.bed` | BED12 of the longest transcript of the 10 most-expressed genes, for `split_bam` |

How the BAM was made, with pysam:

- `samtools view -b chr_head.bam 1:1-30000000`
- `samtools view -s 42.10`, which keeps or drops both reads of a pair together
- Read names replaced with short hex counters, and the AS and per-read PG tags dropped. RustQC reads neither, so no output changes. Qualities, flags and the MD, NH, HI, NM and RG tags are unchanged.
