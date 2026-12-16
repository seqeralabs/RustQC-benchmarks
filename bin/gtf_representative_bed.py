#!/usr/bin/env python3
"""BED12 of one representative transcript per gene, chosen as RustQC chooses it.

RustQC's geneBody_coverage profiles one transcript per gene from the GTF: the one with the
most exonic bases (the last one in file order on a tie), with the gene's chromosome and strand
taken from its first exon line. RSeQC's geneBody_coverage.py instead profiles every entry of a
BED12 file. Giving it this file makes both tools profile the same transcripts, so their
outputs can be compared exactly (tests/lib/checks/GeneBodyCoverage.groovy).

Usage: gtf_representative_bed.py genes.gtf > representative.bed
"""
import sys


def attributes(field):
    """First gene_id and transcript_id of a GTF attribute column (as RustQC reads them)."""
    found = {}
    for attr in field.split(";"):
        attr = attr.strip()
        if not attr:
            continue
        parts = attr.split(None, 1)
        if len(parts) < 2:
            continue
        key, value = parts[0], parts[1].strip().strip('"')
        if key in ("gene_id", "transcript_id") and key not in found:
            found[key] = value
            if len(found) == 2:
                break
    return found.get("gene_id"), found.get("transcript_id")


def main(path):
    genes = {}  # gene_id -> [chrom, strand, {transcript_id: [(start, end), ...]}]
    with open(path) as handle:
        for line in handle:
            line = line.rstrip("\n")
            fields = line.split("\t")
            if len(fields) < 9 or fields[2] != "exon":
                continue
            gene_id, transcript_id = attributes(fields[8])
            if gene_id is None:
                continue
            if transcript_id is None:
                transcript_id = gene_id + "__no_tx"
            gene = genes.setdefault(gene_id, [fields[0], (fields[6] or ".")[0], {}])
            gene[2].setdefault(transcript_id, []).append((int(fields[3]), int(fields[4])))

    for gene_id, (chrom, strand, transcripts) in genes.items():
        best = None
        best_length = -1
        for exons in transcripts.values():
            length = sum(end - start + 1 for start, end in exons)
            if length >= best_length:  # last maximum wins, as Iterator::max_by_key
                best, best_length = exons, length
        exons = sorted(best)
        start = exons[0][0]
        # Overlapping exons are written as they are, as RustQC counts them
        tx_end = max(e for _, e in exons)
        sizes = ",".join(str(e - s + 1) for s, e in exons) + ","
        offsets = ",".join(str(s - start) for s, _ in exons) + ","
        print("\t".join(map(str, [chrom, start - 1, tx_end, gene_id, 0, strand, start - 1, tx_end,
                                  0, len(exons), sizes, offsets])))


if __name__ == "__main__":
    main(sys.argv[1])
