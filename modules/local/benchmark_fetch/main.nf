/*
 * Download one benchmark input once and verify its md5 (setup step: never timed).
 *
 * Staging a 12 GB https input into every task would download it once per task, so the
 * benchmark fetches it here and every tool reads the same file from the work directory.
 * bin/benchmark_fetch.py uses only Python's standard library, so any Python 3 image or conda env works.
 */
process BENCHMARK_FETCH {
    tag "$name"
    label 'process_single'

    conda "conda-forge::python=3.12.8"
    container "docker.io/library/python:3.12-slim"

    input:
    tuple val(name), val(url), val(md5)

    output:
    path name,          emit: file
    path "${name}.md5", emit: md5

    script:
    """
    benchmark_fetch.py '${url}' '${name}' '${md5 ?: ''}'
    """

    stub:
    """
    touch ${name} ${name}.md5
    """
}
