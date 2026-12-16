#!/usr/bin/env bash
# Regenerate the files of the `hs_chr22_edge_cases` dataset (tests/DATASETS.md#edge-case-dataset):
#   test-data/rna/edge_cases/edge_cases.bam{,.bai}   the edge-case BAM
#   test-data/rna/edge_cases/edge_cases_pos0.sam     a SAM with a mapped read at POS 0
#   snapshots/rna/edge_cases_pos0/pos0.flagstat      samtools flagstat of that SAM (the reference
#                                                    of tests/rna/rustqc/sam_pos0.nf.test)
# Needs python3 and samtools (the committed files were made with samtools 1.24) on PATH.
# The reference is the 40 kb chr22 genome.fasta of nf-core/test-datasets, pinned as in
# tests/datasets.yml.
set -euo pipefail
cd "$(dirname "$0")/.."

commit=65d3096343daeb3ae88795314c481d15b89284c5
fasta=$(mktemp -d)/genome.fasta
curl -sSfL "https://raw.githubusercontent.com/nf-core/test-datasets/${commit}/data/genomics/homo_sapiens/genome/genome.fasta" -o "$fasta"

out=test-data/rna/edge_cases
mkdir -p "$out" snapshots/rna/edge_cases_pos0
python3 tests/create_edge_case_data.py "$fasta" | samtools sort --no-PG -o "$out/edge_cases.bam" -
samtools index "$out/edge_cases.bam"
python3 tests/create_edge_case_data.py "$fasta" --pos0 > "$out/edge_cases_pos0.sam"
samtools flagstat "$out/edge_cases_pos0.sam" > snapshots/rna/edge_cases_pos0/pos0.flagstat 2> /dev/null
