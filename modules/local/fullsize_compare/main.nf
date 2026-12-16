process FULLSIZE_COMPARE {
    tag "$meta.id"
    label 'process_single'

    conda "conda-forge::groovy=4.0.22 conda-forge::openjdk=21"
    container 'docker.io/library/groovy:4.0.33-jdk21'

    input:
    tuple val(meta), path(rustqc)
    path upstream, stageAs: 'upstream/*'
    path decoded, stageAs: 'bigwig_decoded'   // RustQC's bigWig tracks as bedGraph (BIGWIG_TO_BEDGRAPH): this image has no UCSC tools
    path tests
    val dataset
    path versions      // pipeline_info/tool_versions.txt: process, tool, version of every task
    val rustqc_image   // the RustQC image that ran (with its digest when pinned)

    output:
    tuple val(meta), path("report"), emit: report
    path "report/status.txt"       , emit: status

    when:
    task.ext.when == null || task.ext.when

    script:
    """
    export RUSTQC_DATASET_SETS=fullsize
    export JAVA_OPTS='-Xmx12g'   // the decoded bigWig tracks are millions of lines
    export RUSTQC_BIGWIG_BEDGRAPH_DIR=\$PWD/bigwig_decoded
    groovy -cp tests/lib tests/lib/checks/FullsizeCompare.groovy \\
        ${dataset} ${rustqc} upstream report ${versions} '${rustqc_image}'
    """

    stub:
    """
    mkdir report
    echo PASS > report/status.txt
    """
}

/*
 * Fails the run when the comparison did not pass. A separate step after FULLSIZE_COMPARE so
 * that the report is published first: `finish` lets the pending publishing complete.
 */
process FULLSIZE_VERDICT {
    errorStrategy 'finish'
    // An exec process runs inside the Nextflow head job and only reads one line, so keep its
    // request small: the base default (6 GB) is more than a 4 GB head job has.
    cpus 1
    memory 1.GB

    input:
    // `val`, not `path`: before Nextflow 26.07 (nextflow-io/nextflow#7272) an exec process
    // gets a `path` input as its bare file name (`status.txt`), which the head job cannot
    // find. A `val` keeps the full path of the file in the upstream task's work directory.
    val status

    exec:
    def verdict = status.text.trim()
    if (verdict == 'UPSTREAM_INVALID') {
        // Not a RustQC failure: the upstream tools' own output is inconsistent. Fail so it is seen.
        error "An upstream reference is invalid (${verdict}); RustQC was not compared with it. The upstream tool's own output is inconsistent, so re-run it (a Resume re-uses the cached upstream task): see report/comparison.md in the output directory"
    }
    if (verdict == 'VERSION_MISMATCH') {
        error "RustQC matches the upstream tools, but an upstream tool ran at a version the RustQC documentation does not claim (${verdict}): see the Tool versions table in report/comparison.md, and tests/expected_tool_versions.yml"
    }
    if (verdict != 'PASS') {
        error "RustQC differs from the upstream tools on the full-size dataset (${verdict}): see report/comparison.md in the output directory"
    }
}
