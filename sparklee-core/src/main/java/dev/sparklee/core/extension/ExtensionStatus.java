package dev.sparklee.core.extension;

/**
 * Snapshot of one extension jar or built-in module for status output.
 *
 * @param id      extension or feature id, or the jar file name when the jar
 *                failed before its manifest could be read
 * @param version extension version, the core version for a built-in module,
 *                or {@code ?} when unknown
 * @param detail  failure reason for {@link ExtensionState#FAILED}, else null
 */
public record ExtensionStatus(String id, String version, ExtensionState state, String detail) {
}
