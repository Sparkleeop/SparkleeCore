package dev.sparklee.core.extension;

/** Lifecycle state of one extension jar, as shown by {@code /sparklee status}. */
public enum ExtensionState {
    ENABLED,
    DISABLED,
    FAILED
}
