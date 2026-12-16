#!/usr/bin/env python3
"""Writes the SAM of the `hs_chr22_edge_cases` dataset (tests/DATASETS.md#edge-case-dataset).

Synthetic paired-end reads on the 40 kb chr22 test genome of nf-core/test-datasets
(genomics/homo_sapiens/genome/genome.fasta, the reference of the hs_chr22_pe_fwd dataset),
placed on the exons of its annotation (genome.gtf). The records cover the cases the clean STAR
BAMs of the other datasets do not have, see CASES below. Standard library only; the output is
the same on every run (fixed seed, no timestamps).

    python3 tests/create_edge_case_data.py genome.fasta > edge_cases.sam
    python3 tests/create_edge_case_data.py genome.fasta --pos0 > edge_cases_pos0.sam

tests/create_edge_case_data.sh runs this and samtools to make the committed BAM and index.
"""
import random
import sys

RNG = random.Random(20261215)
READ_LEN = 50
CONTIG = "chr22"
CONTIG_LEN = 40001
COMP = str.maketrans("ACGT", "TGCA")


def load_reference(path):
    with open(path) as handle:
        lines = handle.read().split("\n")
    assert lines[0].startswith(">" + CONTIG), "expected the chr22 genome.fasta"
    seq = "".join(lines[1:]).upper()
    assert len(seq) == CONTIG_LEN, len(seq)
    return seq


class Builder:
    def __init__(self, reference):
        self.ref = reference
        self.records = []

    def seq(self, pos, length):
        """Reference bases at 1-based `pos`; a run of N in the reference is replaced by A."""
        return self.ref[pos - 1:pos - 1 + length].replace("N", "A")

    def qual(self, length, low=None):
        """Phred+33 qualities: Q40 with a few Q30s; `low` = (start, end) is a run of Q8 bases."""
        quals = [40 if RNG.random() < 0.9 else 30 for _ in range(length)]
        if low:
            for i in range(*low):
                quals[i] = 8
        return "".join(chr(33 + q) for q in quals)

    def add(self, qname, flag, rname, pos, mapq, cigar, rnext, pnext, tlen, seq, qual, *tags):
        self.records.append("\t".join(map(str, [qname, flag, rname, pos, mapq, cigar, rnext, pnext, tlen,
                                               seq, qual] + list(tags))))

    def pair(self, qname, pos1, pos2, rev1=False, mapq=60, flag_add=0, cigar1=None, cigar2=None,
             seq1=None, seq2=None, qual1=None, qual2=None, tags1=(), tags2=(), tlen=None, nh=1):
        """A proper pair, read 1 at pos1 and read 2 at pos2 (read 1 on the reverse strand if rev1)."""
        cigar1 = cigar1 or f"{READ_LEN}M"
        cigar2 = cigar2 or f"{READ_LEN}M"
        span2 = ref_span(cigar2)
        seq1 = seq1 or self.spliced_seq(pos1, cigar1)
        seq2 = seq2 or self.spliced_seq(pos2, cigar2)
        qual1 = qual1 or self.qual(READ_LEN)
        qual2 = qual2 or self.qual(READ_LEN)
        end = max(pos1 + ref_span(cigar1) - 1, pos2 + span2 - 1)
        tlen = tlen if tlen is not None else end - min(pos1, pos2) + 1
        f1, f2 = (83, 163) if rev1 else (99, 147)
        # read 1 forward: r1 is leftmost (+TLEN); read 1 reverse: r2 is leftmost, so r1 has -TLEN
        t1, t2 = (-tlen, tlen) if rev1 else (tlen, -tlen)
        nhtag = f"NH:i:{nh}"
        self.add(qname, f1 | flag_add, CONTIG, pos1, mapq, cigar1, "=", pos2, t1, seq1, qual1, nhtag, "HI:i:1", *tags1)
        self.add(qname, f2 | flag_add, CONTIG, pos2, mapq, cigar2, "=", pos1, t2, seq2, qual2, nhtag, "HI:i:1", *tags2)

    def spliced_seq(self, pos, cigar):
        out, p, n = [], pos, ""
        for ch in cigar:
            if ch.isdigit():
                n += ch
                continue
            length = int(n)
            n = ""
            if ch in "M=X":
                out.append(self.seq(p, length))
                p += length
            elif ch in "ND":
                p += length
        return "".join(out)


def ref_span(cigar):
    span, n = 0, ""
    for ch in cigar:
        if ch.isdigit():
            n += ch
            continue
        if ch in "MDN=X":
            span += int(n)
        n = ""
    return span


def mutate(base):
    return {"A": "C", "C": "G", "G": "T", "T": "A"}[base]


def build(reference):
    b = Builder(reference)
    n = 0

    def name(prefix):
        nonlocal n
        n += 1
        return f"{prefix}{n:03d}"

    # Gene exons (genome.gtf): ENSG1 + 1-2611 (5 exons), -strand gene 3337-6047/8785-9261, the
    # single-exon gene 18725-20784 (-), and the + gene 29885-40000.
    # CASE normal: 36 proper pairs, both orientations, some low-MAPQ (bam_stat/MAPQ filters)
    spots = [(3400, 3520), (3700, 3850), (4000, 4120), (4500, 4650), (5000, 5130), (5400, 5560),
             (5800, 5900), (8800, 8900), (9000, 9120), (18800, 18920), (19000, 19150), (19400, 19500),
             (19700, 19830), (20000, 20120), (20300, 20420), (30000, 30080), (31000, 31120), (32000, 32100),
             (33000, 33140), (34000, 34100), (35000, 35150), (36000, 36100), (37000, 37120), (38000, 38140),
             (39000, 39100), (700, 1040), (1030, 1170), (2440, 2520), (10000, 10120), (12000, 12100),
             (14000, 14150), (16000, 16100), (22000, 22120), (24000, 24100), (26000, 26150), (28000, 28100)]
    for i, (p1, p2) in enumerate(spots):
        mapq = 60 if i % 9 else (0 if i % 2 else 3)
        b.pair(name("pair"), p1, p2, rev1=bool(i % 2), mapq=mapq, nh=1 if mapq == 60 else 3)

    # CASE spliced: reads over the exon 1-2 and exon 3-4 junctions of gene 1 (known junctions)
    for i in range(5):
        b.pair(name("splice"), 100, 1030 + i, cigar1="25M557N25M", rev1=bool(i % 2))
    for i in range(3):
        b.pair(name("splice"), 1170, 2440 + i, cigar1="17M209N33M", rev1=bool(i % 2))
    # a junction the annotation lacks (novel): exon 1 donor to a position inside intron 2
    for i in range(2):
        b.pair(name("novel"), 105, 1030, cigar1="20M700N30M")

    # CASE duplicate: flagged (0x400) pairs and unmarked copies of an earlier pair
    for i in range(4):
        b.pair(name("dupmarked"), 31500, 31600, flag_add=1024)
    for i in range(3):
        b.pair(name("dupunmarked"), 3400, 3520)
    for i in range(2):
        b.pair(name("dupmarked"), 19000, 19150, rev1=True, flag_add=1024)

    # CASE secondary (0x100): secondary alignments of pairs, MAPQ 3, placed away from the primary
    for i in range(3):
        qn = name("secondary")
        b.pair(qn, 36500 + 10 * i, 36600 + 10 * i, nh=2)
        b.pair(qn, 4200 + 10 * i, 4300 + 10 * i, mapq=3, flag_add=256, nh=2,
               seq1=b.seq(36500 + 10 * i, READ_LEN), seq2=b.seq(36600 + 10 * i, READ_LEN))

    # CASE QC-fail (0x200)
    for i in range(3):
        b.pair(name("qcfail"), 33500 + 10 * i, 33600 + 10 * i, flag_add=512)

    # CASE supplementary with SA tag. Read 2 of a *proper pair* is chimeric: its primary record
    # keeps 30 bases at SPOS (30M20S) and an SA tag, the supplementary record (0x800) the other 20
    # bases at 5200 (30S20M). RustQC #249: Qualimap holds such a pair for its supplementary.
    for i in range(3):
        qn = name("chimeric")
        p1, p2, supp = 30200 + 10 * i, 30350 + 10 * i, 5200 + 10 * i
        read2 = b.seq(p2, 30) + b.seq(supp, 20)
        qual2 = b.qual(READ_LEN)
        b.pair(qn, p1, p2, cigar2="30M20S", seq2=read2, qual2=qual2, tlen=p2 + 29 - p1 + 1,
               tags2=(f"SA:Z:{CONTIG},{supp},+,30S20M,60,0",))
        # supplementary: read 2 again, flag 147 + 0x800; mate fields point to read 1
        b.add(qn, 147 | 2048, CONTIG, supp, 60, "30S20M", "=", p1, -(p2 + 29 - p1 + 1), read2, qual2,
              "NH:i:1", "HI:i:1", f"SA:Z:{CONTIG},{p2},+,30M20S,60,0")
    # read 1 of an improper pair (mate on another strand arrangement) with an SA tag
    qn = name("chimeric")
    read1 = b.seq(35500, 30) + b.seq(6100, 20)
    q1 = b.qual(READ_LEN)
    b.add(qn, 65, CONTIG, 35500, 60, "30M20S", "=", 35700, 250, read1, q1, "NH:i:1", "HI:i:1", f"SA:Z:{CONTIG},6100,+,30S20M,60,0")
    b.add(qn, 129, CONTIG, 35700, 60, f"{READ_LEN}M", "=", 35500, -250, b.seq(35700, READ_LEN), b.qual(READ_LEN), "NH:i:1", "HI:i:1")
    b.add(qn, 65 | 2048, CONTIG, 6100, 60, "30S20M", "=", 35700, 0, read1, q1, "NH:i:1", "HI:i:1", f"SA:Z:{CONTIG},35500,+,30M20S,60,0")

    # CASE unmapped, placed: the mate is mapped and the unmapped read takes its position
    for i in range(3):
        qn = name("unmapped_placed")
        p = 34500 + 20 * i
        junk = "".join(RNG.choice("ACGT") for _ in range(READ_LEN))
        if i % 2 == 0:  # read 2 unmapped
            b.add(qn, 73, CONTIG, p, 60, f"{READ_LEN}M", "=", p, 0, b.seq(p, READ_LEN), b.qual(READ_LEN), "NH:i:1", "HI:i:1")
            b.add(qn, 133, CONTIG, p, 0, "*", "=", p, 0, junk, b.qual(READ_LEN), "YS:i:0")
        else:  # read 1 unmapped
            b.add(qn, 69, CONTIG, p, 0, "*", "=", p, 0, junk, b.qual(READ_LEN), "YS:i:0")
            b.add(qn, 137, CONTIG, p, 60, f"{READ_LEN}M", "=", p, 0, b.seq(p, READ_LEN), b.qual(READ_LEN), "NH:i:1", "HI:i:1")
    # CASE unmapped, unplaced: both mates unmapped, RNAME * (sorted last)
    for i in range(4):
        qn = name("unmapped_unplaced")
        for flag in (77, 141):
            junk = "".join(RNG.choice("ACGT") for _ in range(READ_LEN))
            b.add(qn, flag, "*", 0, 0, "*", "*", 0, 0, junk, b.qual(READ_LEN))

    # CASE reads without qualities (QUAL = *): mapped proper pairs, one pair also spliced
    for i in range(3):
        b.pair(name("noqual"), 19800 + 10 * i, 19950 + 10 * i, qual1="*", qual2="*")
    b.pair(name("noqual"), 100, 1040, cigar1="25M557N25M", qual1="*", qual2="*")

    # CASE =/X CIGARs (instead of M); read 1 has one mismatch at offset 25 (NM:i:1)
    for i in range(4):
        p1, p2 = 5600 + 30 * i, 5750 + 30 * i
        s1 = b.seq(p1, READ_LEN)
        s1 = s1[:25] + mutate(s1[25]) + s1[26:]
        b.pair(name("eqx"), p1, p2, cigar1="25=1X24=", cigar2="50=", seq1=s1,
               tags1=("NM:i:1",), tags2=("NM:i:0",))
    # a spliced read with = and N
    b.pair(name("eqx"), 100, 1030, cigar1="25=557N25=", cigar2="50=")

    # CASE soft clips, insertion, deletion
    b.pair(name("indel"), 4800, 4950, cigar1="10S40M",
           seq1=mutate_seq("ACGTACGTAC") + b.seq(4800, 40))
    ins_seq = b.seq(9100, 20) + "ACG" + b.seq(9120, 27)
    b.pair(name("indel"), 9100, 9250, cigar1="20M3I27M", seq1=ins_seq)
    del_seq = b.seq(9300, 25) + b.seq(9327, 25)
    b.pair(name("indel"), 9300, 9450, cigar1="25M2D25M", seq1=del_seq)

    # low-quality run (bases below Q13 are not counted by the RSeQC pileup tools)
    b.pair(name("lowq"), 20500, 20620, qual1=b.qual(READ_LEN, low=(10, 30)))
    return b


def mutate_seq(s):
    return s


def header():
    return ["@HD\tVN:1.6\tSO:unsorted", f"@SQ\tSN:{CONTIG}\tLN:{CONTIG_LEN}", "@SQ\tSN:chrUn\tLN:1000",
            "@PG\tID:create_edge_case_data\tPN:create_edge_case_data.py\tVN:1"]


def pos0_sam(reference):
    """A SAM with a mapped read at POS 0 (the sam parser of htslib treats it as unmapped)."""
    b = Builder(reference)
    b.add("pos0_read", 0, CONTIG, 0, 60, f"{READ_LEN}M", "*", 0, 0, b.seq(1, READ_LEN), b.qual(READ_LEN), "NH:i:1")
    b.add("normal_read", 0, CONTIG, 3400, 60, f"{READ_LEN}M", "*", 0, 0, b.seq(3400, READ_LEN), b.qual(READ_LEN), "NH:i:1")
    b.add("normal_read2", 16, CONTIG, 3500, 60, f"{READ_LEN}M", "*", 0, 0, b.seq(3500, READ_LEN), b.qual(READ_LEN), "NH:i:1")
    hdr = [header()[0].replace("unsorted", "coordinate")] + header()[1:]
    return hdr + b.records


def main():
    reference = load_reference(sys.argv[1])
    if "--pos0" in sys.argv:
        lines = pos0_sam(reference)
    else:
        lines = header() + build(reference).records
    print("\n".join(lines))


if __name__ == "__main__":
    main()
