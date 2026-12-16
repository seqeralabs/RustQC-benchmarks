#!/usr/bin/env python3
"""Run RSeQC tin.py in parallel: split the BED into shards, merge the shards' results.

    tin_shards.py split --bed model.bed --shards N [--prefix shard_] [--order order.tsv]
    tin_shards.py merge --order order.tsv --bam-name sample.bam --prefix sample  shard1.tin.xls shard2.tin.xls ...

split: writes shard_0000.bed ... (balanced by summed exon length, longest transcripts first to the
least loaded shard) and order.tsv. Every transcript is independent in tin.py (it fetches its own reads), so
any partition gives the same values; the rows of a shard keep their BED order, and order.tsv maps each
original row to its (shard, position) so that merge restores the BED order whatever the partition.

merge: writes <prefix>.tin.xls (one header, the rows in the original BED order) and <prefix>.summary.txt,
which cannot be concatenated and is recomputed from the rows exactly as tin.py 5.0.4 does:
  - sample_TINs holds the TIN of every transcript that passed check_min_reads, in BED order. A transcript
    that failed it is written as the float 0.0 and left out; one that passed is written with
    100 * exp(entropy) / L (> 0) or the int 0 when it has no coverage positions, and is kept. So a row
    is left out exactly when its TIN column is the text `0.0`.
  - numpy mean, median and std (population, ddof=0) of that list, printed with str(), under the header
    Bam_file, TIN(mean), TIN(median), TIN(stdev); the first column is the BAM file name. An empty list
    gives nan, as numpy does there.
The merged files are byte-identical to an unsharded tin.py run (tests/rna/upstream/tin_sharded.nf.test).
"""
import argparse
import sys

HEADER = "\t".join(["geneID", "chrom", "tx_start", "tx_end", "TIN"])


def is_row(line):
    """The lines tin.py's genomic_positions() turns into a transcript (its try block, without the results)."""
    if line.startswith(("#", "track", "browser")):
        return False
    try:
        f = line.split()
        int(f[1]); int(f[2]); int(f[6]); int(f[7]); int(f[9])
        sum(int(i) for i in f[10].strip(",").split(","))
        [int(x) for x in f[11].rstrip(",\n").split(",")]
        [int(x) for x in f[10].rstrip(",\n").split(",")]
        f[3]; f[5]
        return True
    except Exception:
        return False


def split(args):
    rows = []  # (chrom, line)
    for line in open(args.bed):
        if is_row(line):
            rows.append((line.split()[0], line.rstrip("\n")))
        elif line.strip() and not line.startswith(("#", "track", "browser")):
            print("[NOTE] skipped (not a 12-column BED line, as tin.py would): " + line, end="", file=sys.stderr)
    n = max(1, min(args.shards, len(rows)))
    # Balance by work, not by count or by chromosome: tin.py's cost for a transcript grows with its exon
    # length (the positions it samples and the reads it fetches), and equal-count contiguous blocks left
    # chr1 and chr2 (22k and 19k transcripts) on two shards that ran 80 min longer than the other 30.
    # Longest-processing-time first on summed exon length: each transcript, longest first, goes to the
    # least loaded shard (ties: fewest rows, then lowest shard), which also fills every shard.
    # Any partition gives the same merged output (see above), so no chromosome stays together.
    def exon_length(line):
        return sum(int(i) for i in line.split()[10].strip(",").split(","))

    load = [0] * n
    shard_rows = [[] for _ in range(n)]
    for i in sorted(range(len(rows)), key=lambda i: (-exon_length(rows[i][1]), i)):
        k = min(range(n), key=lambda s: (load[s], len(shard_rows[s]), s))
        shard_rows[k].append(i)
        load[k] += exon_length(rows[i][1])
    where = {}
    for k, idx in enumerate(shard_rows):
        idx.sort()
        for pos, i in enumerate(idx):
            where[i] = (k, pos)
        with open(f"{args.prefix}{k:04d}.bed", "w") as out:
            for i in idx:
                out.write(rows[i][1] + "\n")
    with open(args.order, "w") as out:
        out.write(f"#shards\t{n}\n")
        for i in range(len(rows)):
            out.write("%d\t%d\n" % where[i])
    print(f"{len(rows)} transcripts in {n} shards, exon bases per shard: {load}", file=sys.stderr)


def merge(args):
    from numpy import mean, median, std  # as tin.py does

    shards = []
    for path in args.xls:
        lines = open(path).read().split("\n")
        if lines and lines[-1] == "":
            lines.pop()
        if not lines or lines[0] != HEADER:
            sys.exit(f"{path}: unexpected header {lines[:1]}")
        shards.append(lines[1:])
    order = [l.split("\t") for l in open(args.order).read().splitlines() if not l.startswith("#")]
    if len(order) != sum(len(s) for s in shards) or any(int(k) >= len(shards) for k, _ in order):
        sys.exit(f"the shards hold {[len(s) for s in shards]} rows, the order file lists {len(order)}")
    rows = [shards[int(k)][int(pos)] for k, pos in order]
    with open(args.prefix + ".tin.xls", "w") as out:
        print(HEADER, file=out)
        for r in rows:
            print(r, file=out)
    sample_tins = []
    for r in rows:
        tin = r.split("\t")[4]
        if tin != "0.0":  # check_min_reads failed: tin.py wrote 0.0 and did not add it to sample_TINs
            sample_tins.append(float(tin))
    with open(args.prefix + ".summary.txt", "w") as out:
        print("\t".join(["Bam_file", "TIN(mean)", "TIN(median)", "TIN(stdev)"]), file=out)
        print("\t".join(str(i) for i in (args.bam_name, mean(sample_tins), median(sample_tins), std(sample_tins))), file=out)


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = p.add_subparsers(dest="cmd", required=True)
    s = sub.add_parser("split")
    s.add_argument("--bed", required=True)
    s.add_argument("--shards", type=int, required=True)
    s.add_argument("--prefix", default="shard_")
    s.add_argument("--order", default="order.tsv")
    s.set_defaults(fn=split)
    m = sub.add_parser("merge")
    m.add_argument("--order", required=True)
    m.add_argument("--bam-name", required=True)
    m.add_argument("--prefix", required=True)
    m.add_argument("xls", nargs="+", help="the shards' tin.xls, in shard order")
    m.set_defaults(fn=merge)
    a = p.parse_args()
    a.fn(a)


if __name__ == "__main__":
    main()
