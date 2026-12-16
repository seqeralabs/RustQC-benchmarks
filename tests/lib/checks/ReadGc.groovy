package checks

/**
 * RSeQC read_GC.py 5.0.4. read_GC.py writes its rows in Python dictionary order, which depends
 * on the order of the reads; RustQC writes them sorted by GC%. The tables are compared as
 * `GC%\tread_count` rows sorted by GC% (numerically), and must otherwise be identical.
 */
class ReadGc extends ToolCheck {

    String getName() { 'read_gc' }

    List<String> getOutputs() { ['rseqc/read_gc/{sample}.GC.xls'] }

    Map<String, String> getReferences() { ['rseqc/read_gc/GC.xls': 'rseqc/read_gc/{sample}.GC.xls'] }

    void crosscheck(Run run) {
        def actual = run.lines(run.output(outputs[0]))
        def expected = run.referenceLines('rseqc/read_gc/GC.xls')
        assert actual[0] == expected[0] : "read_GC header differs: '${actual[0]}' vs '${expected[0]}'"
        assert sortedRows(actual) == sortedRows(expected) : \
            "GC.xls differs from read_GC.py (rows sorted by GC%): ${diff(sortedRows(actual), sortedRows(expected))}"
    }

    Object regressionView(Run run) {
        def rows = sortedRows(run.lines(run.output(outputs[0])))
        return [header: run.lines(run.output(outputs[0]))[0], rows: rows.size(), md5: Run.md5(rows)]
    }

    private static List<String> sortedRows(List<String> lines) {
        return lines.drop(1).findAll { it.trim() }.sort(false) { new BigDecimal(it.split('\t')[0]) }
    }

    private static String diff(List<String> a, List<String> b) {
        def onlyA = a - b
        def onlyB = b - a
        return "${onlyA.size()} row(s) only in RustQC, e.g. ${onlyA.take(3)}; ${onlyB.size()} only upstream, e.g. ${onlyB.take(3)}"
    }
}
