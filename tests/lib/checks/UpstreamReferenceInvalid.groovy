package checks

/**
 * An upstream reference that is wrong by itself, before RustQC is compared with it (for
 * example a dupMatrix whose counts contradict each other). Reported as `upstream_invalid`,
 * not as a RustQC failure. Thrown by ToolCheck.validateReferences().
 */
class UpstreamReferenceInvalid extends RuntimeException {
    UpstreamReferenceInvalid(String message) { super(message) }
}
