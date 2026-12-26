package dev.sparklee.api;

/**
 * Server platform SparkleeCore is running on.
 *
 * <p>Both platforms run the exact same SparkleeCore jar; this only describes
 * which scheduler implementation sits underneath.
 */
public enum PlatformType {
    PAPER,
    FOLIA
}
