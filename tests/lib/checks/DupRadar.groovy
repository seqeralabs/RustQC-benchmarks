package checks

/** dupRadar. Moved from tests/rna/rustqc/dupradar.nf.test (crosscheck as tightened in PR #52). */
class DupRadar extends ToolCheck {

    String getName() { 'dupradar' }

    List<String> getOutputs() { ['dupradar/{sample}_dupMatrix.txt', 'dupradar/{sample}_intercept_slope.txt'] }

    Map<String, String> getReferences() {
        [
            'dupradar/dupMatrix.txt':       'dupradar/gene_data/{sample}_dupMatrix.txt',
            'dupradar/intercept_slope.txt': 'dupradar/intercepts_slope/{sample}_intercept_slope.txt',
        ]
    }

    void validateReferences(Run run) {
        def ref = run.reference('dupradar/dupMatrix.txt')
        if (!ref.isFile()) return
        def problem = validateMatrix(ref.readLines())
        if (problem) throw new UpstreamReferenceInvalid("dupRadar reference ${ref.name} is internally inconsistent: ${problem}")
    }

    /** Relative tolerance on the total read count implied by two rows (values are printed to 15 significant digits). */
    static final double TOTAL_REL_TOL = 1e-9

    /**
     * Internal consistency of a dupRadar dupMatrix (columns: ID, geneLength, allCountsMulti,
     * filteredCountsMulti, dupRateMulti, dupsPerIdMulti, RPKMulti, RPKMMulti, allCounts,
     * filteredCounts, dupRate, dupsPerId, RPK, RPKM). Returns a description of the first problem
     * found, or null if the matrix is consistent:
     *  - on every row, unique counts cannot exceed unique+multi counts, and filtered counts cannot
     *    exceed all counts;
     *  - dupRadar runs four featureCounts calls over the same BAM, so the total N = RPK * 1e6 / RPKM
     *    is one number: the same on every row of the unique columns and of the multi columns, and
     *    the same in both. An upstream run in which featureCounts counted part of the BAM twice
     *    (full-size run 603a) fails here.
     */
    static String validateMatrix(List<String> lines) {
        def rows = lines.findAll { it.trim() }
        if (rows.size() < 2) return 'no data rows'
        Double totalUnique = null, totalMulti = null
        String uniqueAt = null, multiAt = null
        for (int i = 1; i < rows.size(); i++) {
            def f = rows[i].split('\t', -1)
            if (f.length != 14) return "line ${i + 1} has ${f.length} columns, expected 14"
            String id = f[0]
            double allMulti, filtMulti, all, filt
            try {
                allMulti = f[2] as double; filtMulti = f[3] as double; all = f[8] as double; filt = f[9] as double
            } catch (NumberFormatException e) {
                return "gene ${id}: non-numeric count (${f[2]}, ${f[3]}, ${f[8]}, ${f[9]})"
            }
            if (all > allMulti) return "gene ${id}: allCounts ${f[8]} > allCountsMulti ${f[2]}"
            if (filt > filtMulti) return "gene ${id}: filteredCounts ${f[9]} > filteredCountsMulti ${f[3]}"
            if (filt > all) return "gene ${id}: filteredCounts ${f[9]} > allCounts ${f[8]}"
            if (filtMulti > allMulti) return "gene ${id}: filteredCountsMulti ${f[3]} > allCountsMulti ${f[2]}"

            // total implied by the RPK and RPKM columns, from rows with reads
            double[] u = impliedTotal(allMulti > 0 && all > 0, f[12], f[13])
            double[] m = impliedTotal(allMulti > 0, f[6], f[7])
            if (u) {
                if (totalUnique == null) { totalUnique = u[0]; uniqueAt = id }
                else if (!close(u[0], totalUnique)) return "gene ${id}: implied total of the unique columns (RPK*1e6/RPKM) is ${fmt(u[0])}, but ${fmt(totalUnique)} for gene ${uniqueAt}"
            }
            if (m) {
                if (totalMulti == null) { totalMulti = m[0]; multiAt = id }
                else if (!close(m[0], totalMulti)) return "gene ${id}: implied total of the multi columns is ${fmt(m[0])}, but ${fmt(totalMulti)} for gene ${multiAt}"
            }
        }
        if (totalUnique != null && totalMulti != null && !close(totalUnique, totalMulti)) {
            return "implied total of the unique columns is ${fmt(totalUnique)} (gene ${uniqueAt}) but ${fmt(totalMulti)} (gene ${multiAt}) for the multi columns"
        }
        return null
    }

    private static double[] impliedTotal(boolean hasReads, String rpk, String rpkm) {
        if (!hasReads) return null
        try {
            double k = rpk as double, km = rpkm as double
            return (k > 0 && km > 0) ? [k * 1e6 / km] as double[] : null
        } catch (NumberFormatException e) {
            return null
        }
    }

    private static boolean close(double a, double b) { Math.abs(a - b) <= TOTAL_REL_TOL * Math.max(Math.abs(a), Math.abs(b)) }

    private static String fmt(double v) { String.format('%.1f', v) }

    /**
     * RustQC's own dupMatrix and fit, whatever dupRadar did (also on datasets where R fails):
     *  - the dupMatrix is internally consistent (validateMatrix: counts ordering, one implied
     *    total N = RPK * 1e6 / RPKM);
     *  - the fit agrees with the matrix. dupRadar fits the duplication rate against expression, so
     *    when any gene has a duplication rate above 0 the intercept (duprate at low read counts) is
     *    positive and the slope (progression of the rate) is positive; when no gene has one, the fit
     *    is degenerate and the intercept is a round-off residue at 0 (ExactCompare.dupradarFitMatch).
     */
    void sanity(Run run) {
        def matrix = run.lines(run.output(outputs[0]))
        def problem = validateMatrix(matrix)
        assert !problem : "RustQC dupMatrix is internally inconsistent: ${problem}"
        boolean anyDups = matrix.drop(1).findAll { it.trim() }.any { line ->
            def f = line.split('\t', -1)
            f[10] != 'NA' && (f[10] as double) > 0
        }
        def fit = run.lines(run.output(outputs[1])).findAll { it.trim() }.collect { it.substring(it.lastIndexOf(':') + 1).trim() as double }
        assert fit.size() == 2 : "Expected an intercept and a slope line in the RustQC fit, got ${fit.size()}"
        def (intercept, slope) = fit
        if (anyDups) {
            assert intercept > ExactCompare.DUPRADAR_FIT_ZERO : "dupMatrix has duplicates but the intercept is ${intercept} (expected > ${ExactCompare.DUPRADAR_FIT_ZERO})"
            assert slope > 0 : "dupMatrix has duplicates but the slope is ${slope} (expected > 0)"
        } else {
            assert Math.abs(intercept) <= ExactCompare.DUPRADAR_FIT_ABS_TOL : "no gene has a duplication rate, so the fit is degenerate, but the intercept is ${intercept}"
        }
    }

    void crosscheck(Run run) {
        // Measured on hs_chr6_pe_rev: dupMatrix byte-identical to dupRadar (all 14 columns,
        // counts and the derived dupRate/RPK/RPKM columns in R's number formatting).
        run.assertIdentical(outputs[0], 'dupradar/dupMatrix.txt', 'dupMatrix.txt')

        // intercept/slope: same labels; 1e-7 relative (RustQC's own logistic fit vs R's glm()),
        // or 1e-9 absolute for a degenerate fit, which is every dataset but hs_chr6_pe_rev: with no
        // read marked duplicate the duplication rate is 0 for every gene, so the true intercept is 0
        // and both tools return a round-off residue (RustQC ~1e-10, R ~3e-12). See
        // ExactCompare.dupradarFitMatch.
        ExactCompare.dupradarFitMatch(
            run.lines(run.output(outputs[1])),
            run.referenceLines('dupradar/intercept_slope.txt')
        )
    }

    // dupMatrix as md5 + row count; intercept/slope in full.
    Object regressionView(Run run) {
        def matrix = run.lines(run.output(outputs[0]))
        return [
            matrix_md5: Run.md5(matrix),
            genes:      matrix.size() - 1,
            slope:      run.lines(run.output(outputs[1])),
        ]
    }
}
