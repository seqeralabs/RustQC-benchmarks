/*
 * Region BED for split_bam (the pipeline's counterpart of RSeQC's hg38_rRNA.bed): the BED12
 * rows of the transcripts whose GTF lines carry an rRNA gene biotype (gene_biotype or
 * gene_type containing "rRNA"). If the annotation has none, every transcript of the gene model
 * is used, so that split_bam always has regions to classify against.
 */
process SPLIT_BAM_REGIONS {
    tag "$gtf"
    label 'process_single'

    conda "${moduleDir}/../../nf-core/rseqc/splitbam/environment.yml"
    container "${ workflow.containerEngine in ['singularity', 'apptainer'] && !task.ext.singularity_pull_docker_container ?
        'https://community-cr-prod.seqera.io/docker/registry/v2/blobs/sha256/6f/6f44b7933e2c2b1a340dc9485869974eb032d34e81af83716eb381964ee3e5e7/data' :
        'community.wave.seqera.io/library/rseqc_r-base:2e29d2dfda9cef15' }"

    input:
    path gtf
    path bed

    output:
    path 'split_bam_regions.bed', emit: bed

    when:
    task.ext.when == null || task.ext.when

    script:
    """
    awk -F'\\t' '\$3 == "exon" && \$9 ~ /(gene_biotype|gene_type) "[^"]*rRNA[^"]*"/ {
            if (match(\$9, /transcript_id "[^"]*"/)) print substr(\$9, RSTART + 15, RLENGTH - 16)
        }' ${gtf} | sort -u > rrna_transcripts.txt

    if [ -s rrna_transcripts.txt ]; then
        awk -F'\\t' 'NR == FNR { keep[\$1] = 1; next } (\$4 in keep)' rrna_transcripts.txt ${bed} > split_bam_regions.bed
    else
        cp ${bed} split_bam_regions.bed
    fi
    """

    stub:
    """
    touch split_bam_regions.bed
    """
}
