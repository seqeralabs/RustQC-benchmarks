/**
 * Sanity checks on RustQC's dupRadar output, from the output alone (tests/rna/matrix/dupradar_sanity.nf.test).
 * They hold on every dataset, including those with no upstream dupRadar reference (dupRadar fails
 * on hs_chr22_pe_fwd), and say nothing about whether the counts are right (DupRadar.crosscheck does).
 *
 * Definitions: Bioconductor dupRadar, R/analyzeDuprates.r (the dupMatrix) and R/duprateExpFit.r
 * (the fit), mirrored by RustQC's src/rna/dupradar/dupmatrix.rs:
 *
 *   columns         ID geneLength allCountsMulti filteredCountsMulti dupRateMulti dupsPerIdMulti
 *                   RPKMulti PKMMulti allCounts filteredCounts dupRate dupsPerId RPK RPKM
 *                   (dupRadar names the multi-mapper RPKM column "PKMMulti"; RustQC does too)
 *   dupsPerId       = allCounts - filteredCounts                    (and the Multi pair likewise)
 *   dupRate         = (allCounts - filteredCounts) / allCounts      (NA when allCounts is 0: 0/0)
 *   RPK             = counts * (10^3 / geneLength)
 *   RPKM            = RPK * (10^6 / N), N the total mapped fragments of the run (the same for every
 *                   gene, and for the Multi and the unique columns: the four featureCounts calls
 *                   see the same BAM)
 *   intercept_slope = exp(coef(glm(dupRate ~ log10(RPK), family = binomial)))[1:2]
 *
 * Tolerances. Counts are whole numbers and are compared exactly. dupRate, RPK and the
 * implied N come out of floating-point arithmetic and are printed to 15 significant digits
 * (R's format), so they are compared at DERIVED_REL_TOL relative. Measured on the dupMatrix of
 * every dataset of tests/datasets.yml (RustQC dev c0ad3cc) and on the 8 R dupRadar references,
 * the largest relative deviations of the stated formulas were 3.8e-15 (dupRate), 4.9e-15 (RPK)
 * and 1.5e-14 (N = RPK * 1e6 / RPKM against its nearest integer, N <= 6.0e5 reads).
 * 1e-12 leaves two orders of magnitude over those, and is far below any real counting error
 * (one read of N is >= 1.6e-6 relative).
 *
 * The slope is exp(coefficient), so it is positive by construction, and a slope below 1 means
 * the duplication rate FALLS with expression: the reverse of what dupRadar exists to show.
 * Evidence for the rule `slope >= 1 - FIT_TOL`, from the R dupRadar references of the 8
 * datasets that have one: the one dataset with duplicate-marked reads (hs_chr6_pe_rev) has
 * slope 1.5522; the 7 with none have dupRate 0 on every gene, a degenerate fit, and slope
 * 1 within 1.5e-14 (0.999999999999985 at the lowest). RustQC gives 1 within 1.6e-13
 * (0.9999999999998382 at the lowest) on those and 1.5522386 on hs_chr6_pe_rev; on
 * hs_chr22_pe_fwd, where R fails, 1. FIT_TOL = 1e-9 is the absolute tolerance
 * ExactCompare.dupradarFitMatch already uses for a degenerate fit (round-off of a solver that
 * stops at its convergence criterion).
 *
 * The intercept is exp(coefficient) too: positive and finite. With no duplicate in the matrix the
 * true intercept is 0 (ExactCompare.DUPRADAR_FIT_ZERO), and the fit returns a round-off
 * residue: R 2.9e-12 to 5.8e-11 (7 datasets), RustQC 1.0e-10 to 2.2e-10 (those 7 and hs_chr22_pe_fwd).
 */
package checks

class DupRadarSanity {

    static final List<String> COLUMNS = [
        'ID', 'geneLength', 'allCountsMulti', 'filteredCountsMulti', 'dupRateMulti', 'dupsPerIdMulti',
        'RPKMulti', 'PKMMulti', 'allCounts', 'filteredCounts', 'dupRate', 'dupsPerId', 'RPK', 'RPKM',
    ].asImmutable()

    /** Relative tolerance on dupRate, RPK and the implied total N (see the class comment). */
    static final double DERIVED_REL_TOL = 1e-12

    /** Absolute tolerance on "slope >= 1" and "slope == 1" of a degenerate fit (see the class comment). */
    static final double FIT_TOL = 1e-9

    /** An intercept below this is zero for a fit with no duplicates (ExactCompare.DUPRADAR_FIT_ZERO). */
    static final double FIT_ZERO = ExactCompare.DUPRADAR_FIT_ZERO

    /** Check both dupRadar outputs of a run; fails with every problem found. */
    static void check(def ds, def outDir) {
        def run = new Run(ds, outDir)
        def matrix = run.output('dupradar/{sample}_dupMatrix.txt')
        def slope  = run.output('dupradar/{sample}_intercept_slope.txt')
        assert matrix.isFile() : "Missing RustQC output: ${matrix}"
        assert slope.isFile()  : "Missing RustQC output: ${slope}"
        List<String> problems = []
        Map stats = validateMatrix(matrix.readLines(), problems)
        problems += validateFit(slope.readLines(), (stats.dupsTotal as long) > 0)
        assert !problems : "dupRadar sanity check failed on ${ds.id}:\n" + problems.collect { "  - ${it}" }.join('\n')
    }

    /**
     * Rules on the dupMatrix lines; problems are added to `problems` (at most one per rule and
     * gene, and the first 10 overall). Returns `rows` and `dupsTotal` (sum of dupsPerId).
     */
    static Map validateMatrix(List<String> lines, List<String> problems) {
        def rows = lines.findAll { it.trim() }
        if (rows.size() < 2) { problems << 'dupMatrix has no data rows'; return [rows: 0, dupsTotal: 0L] }
        def header = rows[0].split('\t', -1) as List
        if (header != COLUMNS) { problems << "dupMatrix header is ${header}, expected ${COLUMNS}".toString(); return [rows: 0, dupsTotal: 0L] }
        long dupsTotal = 0
        Set<String> seen = []
        Double totalUnique = null, totalMulti = null
        def add = { String p -> if (problems.size() < 10) problems << p }
        for (int i = 1; i < rows.size(); i++) {
            def f = rows[i].split('\t', -1)
            String where = "line ${i + 1}".toString()
            if (f.length != 14) { add("${where}: ${f.length} columns, expected 14".toString()); continue }
            String id = f[0]
            where = "gene ${id} (line ${i + 1})".toString()
            if (!id || !seen.add(id)) add("${where}: empty or duplicate gene ID".toString())

            // whole, non-negative counts and a positive length
            long len = wholeNumber(f[1])
            if (len < 1) add("${where}: geneLength '${f[1]}' is not a positive whole number".toString())
            long[] c = [2, 3, 5, 8, 9, 11].collect { wholeNumber(f[it as int]) } as long[]
            def (allM, filtM, dupsM, all, filt, dups) = c
            if (c.any { it < 0 }) {
                add("${where}: count columns must be non-negative whole numbers, got allCountsMulti=${f[2]} filteredCountsMulti=${f[3]} dupsPerIdMulti=${f[5]} allCounts=${f[8]} filteredCounts=${f[9]} dupsPerId=${f[11]}".toString())
                continue
            }
            dupsTotal += dups

            // dupsPerId = allCounts - filteredCounts, so filtered <= all
            if (dups != all - filt) add("${where}: dupsPerId ${f[11]} != allCounts ${f[8]} - filteredCounts ${f[9]}".toString())
            if (dupsM != allM - filtM) add("${where}: dupsPerIdMulti ${f[5]} != allCountsMulti ${f[2]} - filteredCountsMulti ${f[3]}".toString())
            if (filt > all) add("${where}: filteredCounts ${f[9]} > allCounts ${f[8]}".toString())
            if (filtM > allM) add("${where}: filteredCountsMulti ${f[3]} > allCountsMulti ${f[2]}".toString())
            // unique-mapper counts are a subset of the all-mapper counts
            if (all > allM) add("${where}: allCounts ${f[8]} > allCountsMulti ${f[2]}".toString())
            if (filt > filtM) add("${where}: filteredCounts ${f[9]} > filteredCountsMulti ${f[3]}".toString())

            // dupRate = dupsPerId / allCounts, NA when there are no counts
            String r = dupRateProblem(f[10], dups, all)
            if (r) add("${where}: dupRate ${r}".toString())
            r = dupRateProblem(f[4], dupsM, allM)
            if (r) add("${where}: dupRateMulti ${r}".toString())

            // RPK = counts * 1000 / geneLength
            if (len >= 1) {
                String k = relProblem(f[12], all * 1000d / len, 'RPK')
                if (k) add("${where}: ${k}".toString())
                k = relProblem(f[6], allM * 1000d / len, 'RPKMulti')
                if (k) add("${where}: ${k}".toString())
            }

            // RPKM = RPK * 1e6 / N with one whole-number N per run
            Double nu = impliedTotal(all > 0, f[12], f[13])
            Double nm = impliedTotal(allM > 0, f[6], f[7])
            if (nu != null) {
                if (totalUnique == null) totalUnique = nu
                else if (!close(nu, totalUnique)) add("${where}: implied total RPK*1e6/RPKM is ${nu}, but ${totalUnique} on an earlier gene (unique columns)".toString())
            }
            if (nm != null) {
                if (totalMulti == null) totalMulti = nm
                else if (!close(nm, totalMulti)) add("${where}: implied total RPKMulti*1e6/PKMMulti is ${nm}, but ${totalMulti} on an earlier gene (multi columns)".toString())
            }
        }
        if (totalUnique != null && totalMulti != null && !close(totalUnique, totalMulti)) {
            add("implied total of the unique columns (${totalUnique}) differs from that of the multi columns (${totalMulti})".toString())
        }
        [totalUnique, totalMulti].findAll { it != null }.each { Double n ->
            if (!close(n, Math.rint(n))) add("implied total ${n} (RPK*1e6/RPKM) is not a whole number of fragments".toString())
        }
        return [rows: rows.size() - 1, dupsTotal: dupsTotal]
    }

    /** Rules on the intercept_slope lines: two `label: value` lines, an Int and an Sl. */
    static List<String> validateFit(List<String> lines, boolean hasDuplicates) {
        List<String> problems = []
        def parsed = lines.findAll { it.trim() }.collect { line ->
            int i = line.lastIndexOf(':')
            if (i < 0) { problems << "not a 'label: value' line: '${line}'".toString(); return null }
            Double v = null
            try { v = line.substring(i + 1).trim() as Double } catch (NumberFormatException e) { }
            if (v == null) problems << "value of '${line}' is not a number".toString()
            [label: line.substring(0, i), value: v]
        }
        if (problems) return problems
        if (parsed.size() != 2) return ["expected an intercept and a slope line, got ${parsed.size()} lines".toString()]
        def intercept = parsed.find { it.label.contains('dupRadar Int') }
        def slope     = parsed.find { it.label.contains('dupRadar Sl') }
        if (!intercept || !slope) return ["labels are ${parsed*.label}, expected 'dupRadar Int' and 'dupRadar Sl' lines".toString()]
        double b0 = intercept.value, b1 = slope.value
        if (!Double.isFinite(b0) || b0 <= 0) problems << "intercept ${b0} must be finite and positive (it is exp of a coefficient)".toString()
        if (!Double.isFinite(b1) || b1 <= 0) problems << "slope ${b1} must be finite and positive (it is exp of a coefficient)".toString()
        if (Double.isFinite(b1) && b1 < 1 - FIT_TOL) {
            problems << "slope ${b1} < 1: the duplication rate falls with expression (dupRadar's own results have slope >= 1 - 1.5e-14)".toString()
        }
        if (!hasDuplicates) {
            // dupRate is 0 on every gene: the fit is degenerate, intercept 0 and slope 1
            if (Double.isFinite(b0) && b0 >= FIT_ZERO) problems << "no duplicates in the dupMatrix, but intercept ${b0} >= ${FIT_ZERO}".toString()
            if (Double.isFinite(b1) && Math.abs(b1 - 1) > FIT_TOL) problems << "no duplicates in the dupMatrix, but slope ${b1} is not 1 (tolerance ${FIT_TOL})".toString()
        }
        return problems
    }

    /** The value of a whole-number column, or -1 if it is not one (negative, NA, fractional, text). */
    private static long wholeNumber(String s) {
        if (!(s ==~ /\d+/)) return -1
        try { return Long.parseLong(s) } catch (NumberFormatException e) { return -1 }
    }

    /** null if `text` is a dupRate of dups/all (NA for all == 0), else why not. */
    private static String dupRateProblem(String text, long dups, long all) {
        if (all == 0) return text == 'NA' ? null : "is '${text}', expected NA for zero counts".toString()
        Double v = parse(text)
        if (v == null) return "is '${text}', not a number".toString()
        double expected = dups / (double) all
        if (v < 0 || v > 1) return "${text} is outside [0, 1]".toString()
        return Math.abs(v - expected) <= DERIVED_REL_TOL * expected ? null : "${text} != ${dups}/${all} = ${expected}".toString()
    }

    /** null if `text` is within DERIVED_REL_TOL of `expected`, else why not. */
    private static String relProblem(String text, double expected, String what) {
        Double v = parse(text)
        if (v == null) return "${what} '${text}' is not a number".toString()
        boolean ok = expected == 0 ? v == 0d : Math.abs(v - expected) <= DERIVED_REL_TOL * Math.abs(expected)
        return ok ? null : "${what} ${text} != counts*1000/geneLength = ${expected}".toString()
    }

    private static Double parse(String s) {
        try { return s as Double } catch (NumberFormatException e) { return null }
    }

    /** N = RPK * 1e6 / RPKM of a gene with reads (the total RPKM was derived from), or null. */
    private static Double impliedTotal(boolean hasReads, String rpk, String rpkm) {
        if (!hasReads) return null
        Double k = parse(rpk), km = parse(rpkm)
        return (k != null && km != null && k > 0 && km > 0) ? k * 1e6 / km : null
    }

    private static boolean close(double a, double b) {
        return Math.abs(a - b) <= DERIVED_REL_TOL * Math.max(Math.abs(a), Math.abs(b))
    }
}
