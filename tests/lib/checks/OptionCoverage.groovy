/**
 * Helpers for the RustQC option tests (tests/rna/rustqc/options/*.nf.test): each test runs
 * `rustqc rna` several times with different options (tests/workflows/rustqc_options.nf) and
 * compares the runs with each other, so nothing here needs an upstream reference or a snapshot.
 *
 * Output trees are compared file by file, exactly, except
 *   - plots (*.png, *.svg, *.pdf) and CITATIONS.md (it lists the tools that ran): only their names
 *     are compared
 *   - lines that depend on how RustQC was called, not on what it computed: the featureCounts
 *     `# Program:...Command:"rustqc rna ..."` header, the Qualimap report's date and time, and
 *     the `pdf(...)` / `out_file =` lines of the R plot scripts (they hold the output directory)
 */
package checks

import java.util.zip.GZIPInputStream

class OptionCoverage {

    /** The `rustqc rna` flags that make a run reproducible (the same as conf/modules.config). */
    static final String SEEDS = '--preseq-seed 408 --preseq-seg-len 100000000 --tin-seed 1 --junction-saturation-seed 1'

    // ── Test input ────────────────────────────────────────────────────

    /**
     * Groovy source of the input channel of RUSTQC_OPTION_RUN, one tuple per run. A run is a map:
     *   id       output directory and run name
     *   samples  sample names (the BAMs are linked as <sample>.bam)
     *   bams     BAM paths or URLs; bais: their indexes
     *   gtf      annotation path or URL (optional)
     *   config   `--config` file (optional)
     *   args     the other flags
     * `defaults` are the values every run starts from (a run's own keys win, also a null one).
     */
    static String channel(Map defaults, List<Map> runs) {
        def q = { def v -> "'" + v.toString().replace('\\', '\\\\').replace("'", "\\'") + "'" }
        def f = { def v -> v ? "file(${q(v)}, checkIfExists: true)" : '[]' }
        def tuples = runs.collect { Map run ->
            Map r = defaults + run
            "[ ${q(r.id)}, [ ${r.samples.collect { q(it) }.join(', ')} ], " +
            "[ ${r.bams.collect { f(it) }.join(', ')} ], [ ${r.bais.collect { f(it) }.join(', ')} ], " +
            "${f(r.gtf)}, ${f(r.config)}, ${q(r.args ?: '')} ]"
        }
        return "Channel.of(\n    ${tuples.join(',\n    ')}\n)"
    }

    /** A temporary file with `text`, deleted when the test JVM exits. */
    static File tempFile(String name, String suffix, String text) {
        def f = File.createTempFile(name, suffix)
        f.deleteOnExit()
        f.text = text
        return f
    }

    /** A copy of a (possibly gzipped) GTF with every non-comment line passed through `fn`. */
    static File deriveGtf(def source, String name, Closure<String> fn) {
        def src = new File(source.toString())
        String text = src.name.endsWith('.gz') ?
            new GZIPInputStream(new FileInputStream(src)).getText('UTF-8') : src.getText('UTF-8')
        def out = text.readLines().collect { it.startsWith('#') ? it : fn(it) }.join('\n') + '\n'
        return tempFile(name, '.gtf', out)
    }

    // ── Test output ───────────────────────────────────────────────────

    /** run id -> output directory, from `process.out.results`. */
    static Map<String, File> outputs(def results) {
        return results.collectEntries { [(it[0] as String): new File(it[1].toString())] }
    }

    /** run id -> [exit: RustQC's exit code, log: its console output without colour codes]. */
    static Map<String, Map> statuses(def status) {
        return status.collectEntries {
            [(it[0] as String): [
                exit: new File(it[1].toString()).text.trim() as int,
                log : new File(it[2].toString()).text.replaceAll(/\u001B\[[0-9;]*m/, ''),
            ]]
        }
    }

    /** Files under `dir`: relative '/'-path -> file. */
    static Map<String, File> files(File dir) {
        assert dir.isDirectory() : "Not a directory: ${dir}"
        Map<String, File> out = new FileTree()
        dir.eachFileRecurse(groovy.io.FileType.FILES) { File f ->
            out[dir.toPath().relativize(f.toPath()).toString().replace(File.separator, '/')] = f
        }
        return out
    }

    /** Files whose content is not compared: plots, and CITATIONS.md (it lists the tools that ran). */
    static boolean isPlot(String rel) {
        return rel ==~ /(?i).*\.(png|svg|pdf)/ || rel == 'CITATIONS.md'
    }

    /**
     * The output file names a flat run (--flat-output) gives to the files of a nested run: the
     * tool directory is dropped (`rseqc/<tool>/` too), except that with several samples each
     * Qualimap report stays in its `<sample>.qualimap/` directory.
     */
    static String flatName(String rel) {
        def m = rel =~ /^qualimap\/([^\/]+\.qualimap\/.*)$/
        if (m.matches()) return m.group(1)
        return rel.replaceFirst(/^(rseqc\/[^\/]+|[^\/]+)\//, '')
    }

    // ── Comparison ────────────────────────────────────────────────────

    /** Lines of a text file that depend on the invocation, not on the result (see the class comment). */
    private static List<String> comparable(String rel, File f) {
        def name = rel.tokenize('/').last()
        return f.readLines().findAll { line ->
            if (name.endsWith('.featureCounts.tsv') && line.startsWith('# Program:')) return false
            if (name == 'qualimapReport.html' && line ==~ /.*\d{4}\/\d{2}\/\d{2} \d{2}:\d{2}:\d{2}.*/) return false
            if (name.endsWith('.r') && line ==~ /^(pdf\(|out_file = ).*/) return false
            return true
        }
    }

    /** Null when the two files hold the same result, else a short description of the difference. */
    static String contentDifference(String rel, File a, File b) {
        if (a.bytes == b.bytes) return null
        def x = comparable(rel, a)
        def y = comparable(rel, b)
        if (x == y) return null
        int i = (0..<Math.max(x.size(), y.size())).find { (it < x.size() ? x[it] : null) != (it < y.size() ? y[it] : null) }
        return "line ${i + 1}: '${i < x.size() ? x[i] : '<none>'}' vs '${i < y.size() ? y[i] : '<none>'}'"
    }

    /**
     * Problems found when every file of `actual` (relative path, except plots) is compared with the
     * file `rename(path)` of `reference`: a missing file, or different content. `only` limits the
     * comparison to the paths it accepts.
     */
    static List<String> differences(Map<String, File> actual, Map<String, File> reference,
                                    Closure<String> rename = { it }, Closure<Boolean> only = { true }) {
        List<String> problems = []
        actual.each { rel, file ->
            if (isPlot(rel) || !only(rel)) return
            def refRel = rename(rel)
            def ref = reference[refRel]
            if (ref == null) { problems << "${rel}: no ${refRel} in the reference run"; return }
            def d = contentDifference(rel, file, ref)
            if (d) problems << "${rel} differs from ${refRel}: ${d}"
        }
        return problems
    }

    /** The rows of a biotype counts file (`Biotype<TAB>Count` with a header): [[name, count], ...]. */
    static List<List<String>> biotypeRows(File f) {
        return f.readLines().drop(1).findAll { it }.collect { it.split('\t', -1) as List<String> }
    }
}

/** The files of an output directory by relative path; a GString key finds its String entry. */
class FileTree extends TreeMap<String, File> {
    @Override File get(Object key) { return super.get(key?.toString()) }
    @Override boolean containsKey(Object key) { return super.containsKey(key?.toString()) }
}
