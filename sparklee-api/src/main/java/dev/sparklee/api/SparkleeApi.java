package dev.sparklee.api;

/**
 * Version of the Sparklee extension API.
 *
 * <p>Extensions declare the API version they were built against in their
 * manifest ({@code api-version}). The core loads an extension only when the
 * major version matches and the requested minor is not newer than this one,
 * so {@code 1.0} above accepts {@code 1.0} and older minors of major 1.
 */
public final class SparkleeApi {

    public static final String VERSION = "1.0";

    private static final int CURRENT_MAJOR = 1;
    private static final int CURRENT_MINOR = 0;

    private SparkleeApi() {
    }

    /**
     * @param requested api-version from an extension manifest, for example {@code 1.0}
     * @return true when this core can serve an extension built for {@code requested}
     */
    public static boolean isCompatible(String requested) {
        int[] parsed = parse(requested);
        if (parsed == null) {
            return false;
        }
        return parsed[0] == CURRENT_MAJOR && parsed[1] <= CURRENT_MINOR;
    }

    /**
     * Parses {@code major[.minor[.patch]]} into {@code [major, minor]}.
     *
     * @return the pair, or {@code null} when the text is not a numeric version
     */
    public static int[] parse(String version) {
        if (version == null || version.isBlank()) {
            return null;
        }
        String[] parts = version.trim().split("\\.", -1);
        if (parts.length == 0 || parts.length > 3) {
            return null;
        }
        int[] out = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            try {
                out[i] = Integer.parseInt(parts[i]);
            } catch (NumberFormatException ex) {
                return null;
            }
            if (out[i] < 0) {
                return null;
            }
        }
        if (out.length == 1) {
            return new int[] {out[0], 0};
        }
        return new int[] {out[0], out[1]};
    }

    public static String version() {
        return VERSION;
    }
}
