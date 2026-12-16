package checks

/** Qualimap rnaseq. The crosscheck of tests/rna/rustqc/qualimap.nf.test, as a check of the matrix and full-size runs. */
class Qualimap extends ToolCheck {

    static final List<String> TIERS = ['total', 'high', 'low']

    String getName() { 'qualimap' }

    List<String> getOutputs() {
        ['qualimap/rnaseq_qc_results.txt'] + TIERS.collect { "qualimap/raw_data_qualimapReport/coverage_profile_along_genes_(${it}).txt".toString() }
    }

    // Qualimap's published directory is named after the sample (QUALIMAP_RNASEQ's prefix)
    Map<String, String> getReferences() {
        Map<String, String> refs = ['qualimap/rnaseq_qc_results.txt': 'qualimap/{sample}/rnaseq_qc_results.txt']
        TIERS.each { tier ->
            def name = "qualimap/raw_data_qualimapReport/coverage_profile_along_genes_(${tier}).txt".toString()
            refs[name] = name.replace('qualimap/', 'qualimap/{sample}/')
        }
        return refs
    }

    // Same semantics as qualimap.nf.test, except for the number formats RustQC deliberately does not
    // emulate (RustQC #207 removed the Java Double.toString/DecimalFormat code): the three gene body
    // coverage profiles have the same rows and the same values as doubles (sameValues), and
    // rnaseq_qc_results.txt is identical except "bam file =" / "gff file =" (they name the inputs),
    // `inf` against `∞` (normaliseInfinity) and the order of junction motifs with equal percentages
    // (Java HashMap order: tied runs as sets)
    void crosscheck(Run run) {
        // Every file of raw_data_qualimapReport, not only the three known ones: RustQC and the
        // reference must write the same set of files, and each is compared below if it is a profile
        def rawNames = { File dir -> (dir.isDirectory() ? dir.list() as List<String> : []).sort() }
        def actualNames = rawNames(run.output('qualimap/raw_data_qualimapReport'))
        def expectedNames = rawNames(run.reference('qualimap/raw_data_qualimapReport'))
        assert actualNames == expectedNames : "raw_data_qualimapReport files: RustQC ${actualNames}, upstream ${expectedNames}"
        TIERS.eachWithIndex { tier, i ->
            def rel = outputs[i + 1]
            sameValues(run.lines(run.output(rel)), run.referenceLines(rel), "coverage_profile_along_genes_(${tier}).txt")
        }
        def results = { List<String> lines -> ExactCompare.qualimapMotifTiesAsSets('rnaseq_qc_results.txt', normaliseInfinity(lines)) }
        ExactCompare.exactMatch(
            results(run.output(outputs[0]).readLines()),
            results(run.referenceLines('qualimap/rnaseq_qc_results.txt')),
            ['    bam file = ', '    gff file = ']
        )
    }

    /**
     * Same rows, same values: a value equal as a double is equal whatever its format. RustQC prints a
     * value below 1e-3 in Rust's shortest round-trip decimal (0.000970873786407767), Qualimap's Java
     * Double.toString in E notation (9.70873786407767E-4); RustQC #207 dropped the Java formatting on purpose.
     */
    static void sameValues(List<String> actual, List<String> expected, String what) {
        assert actual.size() == expected.size() : "${what}: ${actual.size()} lines, upstream ${expected.size()}"
        actual.indices.each { i ->
            def a = actual[i].split('\t', -1), e = expected[i].split('\t', -1)
            assert a.length == e.length : "${what} line ${i + 1}: ${actual[i]} vs ${expected[i]}"
            a.indices.each { j ->
                if (a[j] == e[j]) return
                def x = a[j].isDouble() ? a[j].toDouble() : null, y = e[j].isDouble() ? e[j].toDouble() : null
                assert x != null && x == y : "${what} line ${i + 1}, column ${j + 1}: '${a[j]}' vs upstream '${e[j]}'"
            }
        }
    }

    /** `inf`/`-inf` (RustQC, Rust's float display) and `∞`/`-∞` (Qualimap's DecimalFormat) as one value, `∞` (RustQC #207). */
    static List<String> normaliseInfinity(List<String> lines) {
        return lines.collect { it.replaceAll(/(?<![A-Za-z])(-?)inf(?![A-Za-z])/) { all, sign -> sign + '∞' } }
    }

    Object regressionView(Run run) {
        return outputs.collectEntries { rel ->
            def lines = run.output(rel).readLines().findAll { !it.startsWith('#') }
            [(rel.tokenize('/').last()): [md5: Run.md5(lines), rows: lines.size()]]
        }
    }
}
