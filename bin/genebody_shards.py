#!/usr/bin/env python3
"""Run RSeQC geneBody_coverage.py in parallel: split the BED into shards, merge the shards' results.

    genebody_shards.py split --bed model.bed --shards N [--min-length 100] [--prefix shard_]
    genebody_shards.py merge --bam-name sample.bam --prefix sample  shard1.geneBodyCoverage.txt ...

Why the shards can be merged exactly (RSeQC 5.0.4, scripts/geneBody_coverage.py):
  - genebody_percentile() turns every BED line into 100 positions of its own, keyed by
    chrom_start_end_name_strand (a later line with the same key replaces the earlier one), and drops a
    transcript whose exon bases number less than `-l` (100).
  - genebody_coverage() walks the transcripts one at a time: a transcript's 100 coverage values depend only on
    the BAM and on that transcript, and are added into aggregated_cvg[i] (i = 0..99, 5'->3' after reversing
    minus-strand transcripts). The output row is the sum over transcripts, so the per-index sums of disjoint
    shards add up to the sum of the whole BED, and integer addition does not depend on the order.
  - The row's text depends on the type of each sum: aggregated_cvg is a defaultdict(int); a position without
    a pileup column keeps `coverage[i] = 0.0` (a float), a covered one is an int. The sum is a float, and is
    printed as `123.0`, as soon as one transcript added a float at that index, and an int (`123`) otherwise.
    The merge therefore prints a float exactly when any shard's value at that index is a float.
  - A BAM with no coverage signal (empty aggregated_cvg) gets no row at all (the header only).
  - The .r script (and the pdf Rscript draws from it) are written from the txt file, so the merge
    writes them with the same code (Rcode_write is copied from 5.0.4, unchanged).

split: writes shard_0000.bed ... (the transcripts that genebody_percentile keeps, one per key, balanced by
work: the pileup of a transcript covers its genomic span, so the span is the load; longest first to the least
loaded shard).

merge: writes <prefix>.geneBodyCoverage.txt, .r and runs Rscript for the pdf, as geneBody_coverage.py does.
The merged files are byte-identical to an unsharded run (tests/rna/upstream/genebody_sharded.nf.test).
"""
import argparse
import operator
import subprocess
import sys
from os.path import basename

LIMIT = 2 ** 53  # integers are exact as floats below this: a larger sum is refused, not rounded


def bed_transcripts(path, min_length):
    """The transcripts genebody_percentile() keeps: {key: (line, span)}, in BED order of the last occurrence."""
    kept = {}
    for line in open(path, "r"):
        try:
            if line.startswith(("#", "track", "browser")):
                continue
            fields = line.split()
            chrom = fields[0]
            tx_start = int(fields[1])
            tx_end = int(fields[2])
            name = fields[3]
            strand = fields[5]
            key = "_".join([str(j) for j in (chrom, tx_start, tx_end, name, strand)])
            exon_starts = [int(x) + tx_start for x in fields[11].rstrip(",\n").split(",")]
            exon_sizes = [int(x) for x in fields[10].rstrip(",\n").split(",")]
            exon_ends = [s + z for s, z in zip(exon_starts, exon_sizes)]
        except Exception:
            print("[NOTE:input bed must be 12-column] skipped this line: " + line, end=" ", file=sys.stderr)
            continue
        # gene_all_base: range(st + 1, end + 1) per exon, in the script
        n_bases = sum(len(range(s + 1, e + 1)) for s, e in zip(exon_starts, exon_ends))
        if n_bases < min_length:
            continue
        kept.pop(key, None)  # dict assignment keeps the first position but the last value; order does not matter here
        kept[key] = (line.rstrip("\n"), max(exon_ends) - min(exon_starts))
    return kept


def split(args):
    kept = list(bed_transcripts(args.bed, args.min_length).values())
    n = max(1, min(args.shards, len(kept)))
    load = [0] * n
    shard_rows = [[] for _ in range(n)]
    for i in sorted(range(len(kept)), key=lambda i: (-kept[i][1], i)):
        k = min(range(n), key=lambda s: (load[s], len(shard_rows[s]), s))
        shard_rows[k].append(i)
        load[k] += kept[i][1]
    for k, idx in enumerate(shard_rows):
        idx.sort()
        with open(f"{args.prefix}{k:04d}.bed", "w") as out:
            for i in idx:
                out.write(kept[i][0] + "\n")
    print(f"{len(kept)} transcripts in {n} shards, genomic bases per shard: {load}", file=sys.stderr)


def valid_name(s):
    """As geneBody_coverage.py 5.0.4."""
    symbols = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789_."
    digit = "0123456789"
    rid = "_".join(i for i in s.split())
    if rid[0] in digit:
        rid = "V" + rid
    tmp = ""
    for i in rid:
        if i in symbols:
            tmp = tmp + i
        else:
            tmp = tmp + "_"
    return tmp


def pearson_moment_coefficient(lst):
    """As geneBody_coverage.py 5.0.4."""
    from numpy import mean, std

    mid_value = lst[int(len(lst) / 2)]
    sigma = std(lst, ddof=1)
    tmp = []
    for i in lst:
        tmp.append(((i - mid_value) / sigma) ** 3)
    return mean(tmp)


def Rcode_write(dataset, file_prefix, format="pdf", colNum=100):
    """As geneBody_coverage.py 5.0.4 (copied unchanged: the .r file has to match byte for byte)."""
    ROUT = open(file_prefix + ".r", "w")
    names = []
    datas = []
    for name, data, tmp in dataset:
        names.append(name)
        datas.append(data)
        print(name + " <- c(" + ",".join([str(i) for i in data]) + ")", file=ROUT)

    tick_pos = [1, 10, 20, 30, 40, 50, 60, 70, 80, 90, 100]
    tick_lab = [1, 10, 20, 30, 40, 50, 60, 70, 80, 90, 100]

    # do not generate heatmap if only 1 sample
    if len(names) >= 3:
        print("data_matrix" + " <- matrix(c(" + ",".join(names) + "), byrow=T, " + "ncol=" + str(colNum) + ")", file=ROUT)
        print("rowLabel <- c(" + ",".join(['"' + i + '"' for i in names]) + ")", file=ROUT)
        print("\n", file=ROUT)
        print('%s("%s.%s")' % (format.lower(), file_prefix + ".heatMap", format.lower()), file=ROUT)
        print("rc <- cm.colors(ncol(data_matrix))", file=ROUT)
        print("heatmap(data_matrix" + ', scale=c("none"),keep.dendro=F, labRow = rowLabel ' + ',Colv = NA,Rowv = NA,labCol=NA,col=cm.colors(256),margins = c(6, 8),ColSideColors = rc,cexRow=1,cexCol=1,xlab="Gene body percentile (5\'->3\')", add.expr=x_axis_expr <- axis(side=1,at=c(%s),labels=c(%s)))' % (",".join([str(i) for i in tick_pos]), ",".join(['"' + str(i) + '"' for i in tick_lab])), file=ROUT)
        print("dev.off()", file=ROUT)

    print("\n", file=ROUT)

    print('%s("%s.%s")' % (format.lower(), file_prefix + ".curves", format.lower()), file=ROUT)
    print("x=1:%d" % (colNum), file=ROUT)
    print('icolor = colorRampPalette(c("#7fc97f","#beaed4","#fdc086","#ffff99","#386cb0","#f0027f"))(%d)' % (len(names)), file=ROUT)

    if len(names) == 1:
        print("plot(x,%s,type='l',xlab=\"Gene body percentile (5'->3')\", ylab=\"Coverage\",lwd=0.8,col=icolor[1])" % (names[0]), file=ROUT)

    elif len(names) >= 2 and len(names) <= 6:
        print("plot(x,%s,type='l',xlab=\"Gene body percentile (5'->3')\", ylab=\"Coverage\",lwd=0.8,col=icolor[1])" % (names[0]), file=ROUT)
        for i in range(1, len(names)):
            print("lines(x,%s,type='l',col=icolor[%d])" % (names[i], i + 1), file=ROUT)
        print("legend(0,1,fill=icolor[%d:%d], legend=c(%s))" % (1, len(names), ",".join(["'" + str(n) + "'" for n in names])), file=ROUT)

    elif len(names) > 6:
        print("layout(matrix(c(1,1,1,2,1,1,1,2,1,1,1,2), 4, 4, byrow = TRUE))", file=ROUT)
        print("plot(x,%s,type='l',xlab=\"Gene body percentile (5'->3')\", ylab=\"Coverage\",lwd=0.8,col=icolor[1])" % (names[0]), file=ROUT)
        for i in range(1, len(names)):
            print("lines(x,%s,type='l',col=icolor[%d])" % (names[i], i + 1), file=ROUT)
        print("par(mar=c(1,0,2,1))", file=ROUT)
        print("plot.new()", file=ROUT)
        print("legend(0,1,fill=icolor[%d:%d],legend=c(%s))" % (1, len(names), ",".join(["'" + str(n) + "'" for n in names])), file=ROUT)

    print("dev.off()", file=ROUT)
    ROUT.close()


def parse_value(token):
    """An int stays an int, anything else (`12.0`, `1e+16`) is a float: the type decides how the sum is printed."""
    try:
        return int(token)
    except ValueError:
        return float(token)


def merge(args):
    # The sums per index, and whether a float went into them
    totals, is_float = [], []
    for path in args.txt:
        lines = open(path).read().split("\n")
        if not lines or not lines[0].startswith("Percentile\t"):
            sys.exit(f"{path}: unexpected header {lines[:1]}")
        rows = [l for l in lines[1:] if l.strip()]
        if len(rows) > 1:
            sys.exit(f"{path}: {len(rows)} rows, expected at most one (one BAM per run)")
        for r in rows:
            for i, token in enumerate(r.split("\t")[1:]):
                v = parse_value(token)
                if i == len(totals):
                    totals.append(0)
                    is_float.append(False)
                totals[i] += v
                is_float[i] = is_float[i] or isinstance(v, float)
    if any(abs(t) >= LIMIT for t in totals):
        sys.exit("a sum exceeds 2**53: it cannot be added exactly as floats, as geneBody_coverage.py does")
    values = [str(float(t)) if f else str(t) for t, f in zip(totals, is_float)]

    prefix = args.prefix
    out_txt = prefix + ".geneBodyCoverage.txt"
    with open(out_txt, "w") as out:
        print("Percentile\t" + "\t".join(str(i) for i in range(1, 101)), file=out)
        # No row without coverage signal ("Cannot get coverage signal ... Skip")
        if values:
            print(valid_name(basename(args.bam_name).replace(".bam", "")) + "\t" + "\t".join(values), file=out)

    # The rest of main(): the R script from the table (a failure here is a failure there)
    dataset = []
    for line in open(out_txt, "r"):
        line = line.strip()
        if line.startswith("Percentile"):
            continue
        f = line.split()
        name = f[0]
        dat = [float(i) for i in f[1:]]
        skewness = pearson_moment_coefficient(dat)
        dataset.append((name, [(i - min(dat)) / (max(dat) - min(dat)) for i in dat], skewness))
    dataset.sort(key=operator.itemgetter(2), reverse=True)
    Rcode_write(dataset, prefix + ".geneBodyCoverage", format="pdf")
    try:
        subprocess.call("Rscript " + prefix + ".geneBodyCoverage.r", shell=True)
    except Exception:
        print("Cannot generate pdf file from " + prefix + ".geneBodyCoverage.r", file=sys.stderr)


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = p.add_subparsers(dest="cmd", required=True)
    s = sub.add_parser("split")
    s.add_argument("--bed", required=True)
    s.add_argument("--shards", type=int, required=True)
    s.add_argument("--min-length", type=int, default=100)
    s.add_argument("--prefix", default="shard_")
    s.set_defaults(fn=split)
    m = sub.add_parser("merge")
    m.add_argument("--bam-name", required=True)
    m.add_argument("--prefix", required=True)
    m.add_argument("txt", nargs="+", help="the shards' geneBodyCoverage.txt")
    m.set_defaults(fn=merge)
    a = p.parse_args()
    a.fn(a)


if __name__ == "__main__":
    main()
