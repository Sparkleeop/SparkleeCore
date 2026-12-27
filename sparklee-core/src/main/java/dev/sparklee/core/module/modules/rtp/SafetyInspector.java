package dev.sparklee.core.module.modules.rtp;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import org.bukkit.Material;

/**
 * Pure landing-spot rules shared by the live world scan and the unit tests.
 *
 * <p>A spot is a pair of blocks the player stands in: feet at {@code y} and
 * head at {@code y + 1}, with solid, safe ground at {@code y - 1}. Feet and
 * head must be non-solid and neither may be an unsafe material (water, lava,
 * fire, powder snow, leaves and so on). The ground must be solid and safe
 * (not cactus, magma, leaves, ...). Blacklisted biomes reject the column
 * outright, and in Nether worlds the scan never goes above the configured
 * roof limit, so the search stays below the bedrock roof.
 *
 * <p>Blocks are read through {@link BlockSource}; live code runs this on the
 * region thread owning the column, tests supply a fake grid.
 */
public final class SafetyInspector {

    private SafetyInspector() {
    }

    /** Read-only view of the world column being inspected. */
    public interface BlockSource {
        Material materialAt(int x, int y, int z);

        /** Biome id at the position, for example {@code minecraft:ocean} or {@code mypack:volcano}. */
        String biomeId(int x, int y, int z);

        /**
         * Whether {@code material} is a solid block. The live world returns
         * {@code Material#isSolid()}; tests supply a headless classification
         * because Paper's block registry is not available without a server.
         */
        boolean solid(Material material);

        int minHeight();

        int maxHeight();

        boolean isNether();
    }

    /** Immutable safety rules snapshot, taken from {@code features/rtp.yml}. */
    public record Rules(
            int minY,
            int maxY,
            int netherMaxY,
            Set<Material> unsafeMaterials,
            Set<String> blacklistedBiomes) {

        public Rules {
            unsafeMaterials = unsafeMaterials == null ? Set.of() : Collections.unmodifiableSet(
                    new LinkedHashSet<>(unsafeMaterials));
            blacklistedBiomes = blacklistedBiomes == null ? Set.of() : Collections.unmodifiableSet(
                    new LinkedHashSet<>(blacklistedBiomes));
        }

        public static Rules fromConfig(RtpConfig config) {
            RtpConfig.Settings s = config.settings();
            return new Rules(s.minY(), s.maxY(), s.netherMaxY(), s.unsafeMaterials(), s.blacklistedBiomes());
        }
    }

    /** A safe landing block position: the player's feet go at {@code (x, y, z)}. */
    public record Spot(int x, int y, int z) {
    }

    /**
     * Scans the column at {@code (x, z)} from the top down and returns the
     * highest safe standing spot, or empty when the column has none.
     */
    public static Optional<Spot> findSpot(BlockSource source, Rules rules, int x, int z) {
        int lowestGround = Math.max(rules.minY(), source.minHeight() + 1);
        int top = Math.min(rules.maxY(), source.maxHeight() - 2);
        if (source.isNether()) {
            top = Math.min(top, rules.netherMaxY());
        }
        if (top < lowestGround) {
            return Optional.empty();
        }
        for (int y = top; y >= lowestGround; y--) {
            Material feet = safeMaterial(source.materialAt(x, y, z));
            if (!isPassable(feet, source, rules)) {
                continue;
            }
            Material head = safeMaterial(source.materialAt(x, y + 1, z));
            if (!isPassable(head, source, rules)) {
                continue;
            }
            Material ground = safeMaterial(source.materialAt(x, y - 1, z));
            if (!isSafeGround(ground, source, rules)) {
                continue;
            }
            if (isBlacklistedBiome(source.biomeId(x, y, z), rules.blacklistedBiomes())) {
                // The whole column shares this surface biome; no need to scan further down.
                return Optional.empty();
            }
            return Optional.of(new Spot(x, y, z));
        }
        return Optional.empty();
    }

    private static Material safeMaterial(Material material) {
        return material == null ? Material.AIR : material;
    }

    private static boolean isPassable(Material material, BlockSource source, Rules rules) {
        return !source.solid(material) && !rules.unsafeMaterials().contains(material);
    }

    private static boolean isSafeGround(Material material, BlockSource source, Rules rules) {
        return source.solid(material) && !rules.unsafeMaterials().contains(material);
    }

    /** Matches a configured biome id against an actual id, defaulting the namespace to minecraft. */
    public static boolean isBlacklistedBiome(String actualBiomeId, Set<String> configured) {
        if (actualBiomeId == null || configured.isEmpty()) {
            return false;
        }
        String actual = RtpConfig.normalizeBiome(actualBiomeId);
        for (String blocked : configured) {
            if (RtpConfig.normalizeBiome(blocked).equals(actual)) {
                return true;
            }
        }
        return false;
    }
}
