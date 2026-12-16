/**
 * Identity of RustQC's outputs across input formats (tests/rna/rustqc/input_formats.nf.test):
 * the `rustqc/` tree of a CRAM 3.0, a CRAM 3.1 and a SAM run against that of the BAM run.
 *
 * Every file is compared as lines, except plots and CITATIONS.md (as ReleaseRegression does),
 * after replacing the input file name by the BAM's (featureCounts, TIN and Qualimap echo it) and
 * dropping the version/command-line lines of ReleaseRegression.VOLATILE_LINES. Unlike
 * ReleaseRegression there are no accepted differences: any other difference fails.
 */
package checks

import java.nio.file.FileSystems
import java.nio.file.Path

class InputFormats {

    static final Map<String, String> EXTENSIONS = [cram30: 'cram', cram31: 'cram', sam: 'sam'].asImmutable()

    /** @param dirs format (bam, cram30, cram31, sam) -> its `rustqc/` output directory */
    static void compare(def ds, Map dirs) {
        File bam = new File(dirs.bam.toString())
        def failures = []
        EXTENSIONS.each { format, ext ->
            File other = new File(dirs[format].toString())
            def bamFiles = ReleaseRegression.relativeFiles(bam).findAll { !ReleaseRegression.isExcluded(it) }
            def otherFiles = ReleaseRegression.relativeFiles(other).findAll { !ReleaseRegression.isExcluded(it) }
            (bamFiles - otherFiles).sort().each { failures << "${format}: missing ${it}" }
            (otherFiles - bamFiles).sort().each { failures << "${format}: extra ${it}" }
            bamFiles.intersect(otherFiles).sort().each { rel ->
                def a = normalised(rel, new File(bam, rel), ds, 'bam')
                def b = normalised(rel, new File(other, rel), ds, ext)
                if (a != b) {
                    def at = (0..<Math.max(a.size(), b.size())).findAll { (it < a.size() ? a[it] : null) != (it < b.size() ? b[it] : null) }
                    failures << "${format}: ${rel} differs from the BAM run in ${at.size()} line(s); first:\n" +
                        at.take(3).collect { "    line ${it + 1}\n      bam: ${it < a.size() ? a[it].take(200) : '(none)'}\n      ${format}: ${it < b.size() ? b[it].take(200) : '(none)'}" }.join('\n')
                }
            }
            println "input formats [${ds.id}]: ${format}: ${bamFiles.intersect(otherFiles).size()} files compared with the BAM run"
        }
        assert !failures : "RustQC output differs between input formats on '${ds.id}':\n" + failures.join('\n')
    }

    private static List<String> normalised(String rel, File f, def ds, String ext) {
        def stem = ds.sample as String  // the workflow names every copy <sample>.<ext>
        return f.readLines()
            .collect { it.replace("${stem}.${ext}".toString(), "${stem}.bam".toString()) }
            .findAll { line ->
                !ReleaseRegression.VOLATILE_LINES.any { v ->
                    FileSystems.getDefault().getPathMatcher('glob:' + v.glob).matches(Path.of(rel)) && line ==~ v.regex
                }
            }
    }
}
