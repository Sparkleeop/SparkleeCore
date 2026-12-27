package dev.sparklee.core.module.modules.rtp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.core.module.modules.rtp.SafetyInspector.BlockSource;
import dev.sparklee.core.module.modules.rtp.SafetyInspector.Rules;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;

class SafetyInspectorTest {

    private static final class Grid implements BlockSource {
        final Map<String, Material> blocks = new HashMap<>();
        final Map<String, String> biomes = new HashMap<>();
        int minHeight = -64;
        int maxHeight = 320;
        boolean nether;
        int queries;
        int maxYQueried = Integer.MIN_VALUE;

        private static String key(int x, int y, int z) {
            return x + "," + y + "," + z;
        }

        private static String column(int x, int z) {
            return x + "," + z;
        }

        Grid set(int x, int y, int z, Material material) {
            blocks.put(key(x, y, z), material);
            return this;
        }

        Grid fill(int x, int fromY, int toY, int z, Material material) {
            for (int y = fromY; y <= toY; y++) {
                set(x, y, z, material);
            }
            return this;
        }

        Grid biome(int x, int y, int z, String id) {
            biomes.put(column(x, z), id);
            return this;
        }

        Grid bounds(int minHeight, int maxHeight) {
            this.minHeight = minHeight;
            this.maxHeight = maxHeight;
            return this;
        }

        Grid nether(boolean nether) {
            this.nether = nether;
            return this;
        }

        @Override
        public Material materialAt(int x, int y, int z) {
            queries++;
            if (y > maxYQueried) {
                maxYQueried = y;
            }
            if (y < minHeight || y >= maxHeight) {
                return Material.AIR;
            }
            return blocks.getOrDefault(key(x, y, z), Material.AIR);
        }

        @Override
        public String biomeId(int x, int y, int z) {
            return biomes.getOrDefault(column(x, z), "minecraft:plains");
        }

        private static final Set<Material> NON_SOLID = EnumSet.of(
                Material.AIR, Material.CAVE_AIR, Material.VOID_AIR, Material.WATER, Material.LAVA,
                Material.FIRE, Material.SOUL_FIRE, Material.POWDER_SNOW, Material.SWEET_BERRY_BUSH,
                Material.CAMPFIRE, Material.SOUL_CAMPFIRE);

        @Override
        public boolean solid(Material material) {
            return material != null && !NON_SOLID.contains(material);
        }

        @Override
        public int minHeight() {
            return minHeight;
        }

        @Override
        public int maxHeight() {
            return maxHeight;
        }

        @Override
        public boolean isNether() {
            return nether;
        }
    }

    private static Rules defaults() {
        return Rules.fromConfig(RtpConfig.defaults());
    }

    private static Optional<SafetyInspector.Spot> find(Grid grid, Rules rules) {
        return SafetyInspector.findSpot(grid, rules, 0, 0);
    }

    @Test
    void defaultRulesMatchConfigAndCoverEveryUnsafeMaterial() {
        Rules rules = defaults();
        RtpConfig.Settings settings = RtpConfig.defaults().settings();
        assertEquals(settings.minY(), rules.minY());
        assertEquals(settings.maxY(), rules.maxY());
        assertEquals(settings.netherMaxY(), rules.netherMaxY());
        assertEquals(settings.unsafeMaterials(), rules.unsafeMaterials());
        assertEquals(settings.blacklistedBiomes(), rules.blacklistedBiomes());

        for (String expected : Set.of("WATER", "LAVA", "FIRE", "SOUL_FIRE", "CACTUS", "MAGMA_BLOCK",
                "POWDER_SNOW", "SWEET_BERRY_BUSH", "CAMPFIRE", "SOUL_CAMPFIRE", "OAK_LEAVES", "SPRUCE_LEAVES",
                "BIRCH_LEAVES", "JUNGLE_LEAVES", "ACACIA_LEAVES", "DARK_OAK_LEAVES", "MANGROVE_LEAVES",
                "CHERRY_LEAVES", "AZALEA_LEAVES", "FLOWERING_AZALEA_LEAVES", "PALE_OAK_LEAVES")) {
            assertTrue(rules.unsafeMaterials().contains(Material.valueOf(expected)), expected);
        }
        for (String biome : Set.of("minecraft:ocean", "minecraft:deep_ocean", "minecraft:cold_ocean",
                "minecraft:deep_cold_ocean", "minecraft:lukewarm_ocean", "minecraft:deep_lukewarm_ocean",
                "minecraft:warm_ocean", "minecraft:deep_frozen_ocean", "minecraft:frozen_ocean")) {
            assertTrue(rules.blacklistedBiomes().contains(biome), biome);
        }
    }

    @Test
    void picksHighestSafeSpotWithTwoBlockRoom() {
        Grid grid = new Grid();
        grid.set(0, 50, 0, Material.STONE).fill(0, 51, 52, 0, Material.AIR);
        grid.set(0, 100, 0, Material.STONE).fill(0, 101, 102, 0, Material.AIR);
        Optional<SafetyInspector.Spot> spot = find(grid, defaults());
        assertTrue(spot.isPresent());
        assertEquals(101, spot.get().y(), "highest safe spot wins");
        assertEquals(0, spot.get().x());
        assertEquals(0, spot.get().z());

        // A single block of headroom is not enough: ground at 50, air at 51 and a
        // solid ceiling from 52 to the build limit. A lower open spot at 21 must win.
        Grid lowCeiling = new Grid().bounds(0, 64);
        lowCeiling.set(0, 50, 0, Material.STONE).fill(0, 51, 51, 0, Material.AIR);
        lowCeiling.fill(0, 52, 63, 0, Material.STONE);
        lowCeiling.set(0, 20, 0, Material.STONE).fill(0, 21, 22, 0, Material.AIR);
        assertEquals(21, find(lowCeiling, defaults()).orElseThrow().y(),
                "spot under the low ceiling at 51 is rejected, lower open spot wins");

        // A column whose only opening has one block of headroom is rejected entirely.
        Grid onlyLowCeiling = new Grid().bounds(0, 64);
        onlyLowCeiling.set(0, 50, 0, Material.STONE).fill(0, 51, 51, 0, Material.AIR);
        onlyLowCeiling.fill(0, 52, 63, 0, Material.STONE);
        assertTrue(find(onlyLowCeiling, defaults()).isEmpty());
    }

    @Test
    void everyUnsafeMaterialIsRejectedAsGroundFeetAndHead() {
        Rules rules = defaults();
        long tested = 0;
        for (Material unsafe : rules.unsafeMaterials()) {
            tested++;
            // A known safe base spot at feet y=10 (ground at 9).
            Grid asGround = base();
            asGround.set(0, 20, 0, unsafe).fill(0, 21, 22, 0, Material.AIR);
            assertEquals(10, find(asGround, rules).orElseThrow().y(),
                    unsafe + " rejected as ground block");

            Grid asFeet = base();
            asFeet.set(0, 20, 0, Material.STONE).set(0, 21, 0, unsafe).fill(0, 22, 22, 0, Material.AIR);
            assertEquals(10, find(asFeet, rules).orElseThrow().y(),
                    unsafe + " rejected as feet block");

            Grid asHead = base();
            asHead.set(0, 20, 0, Material.STONE).fill(0, 21, 21, 0, Material.AIR).set(0, 22, 0, unsafe);
            assertEquals(10, find(asHead, rules).orElseThrow().y(),
                    unsafe + " rejected as head block");
        }
        assertEquals(RtpConfig.DEFAULT_UNSAFE_MATERIALS.size(), tested);
        assertEquals(21, tested, "every default unsafe material is exercised");

        // Non-solid unsafe materials are rejected specifically by the unsafe list:
        // with an empty unsafe list the same column would be accepted.
        Rules emptyUnsafe = new Rules(-64, 320, 127, Set.of(), rules.blacklistedBiomes());
        for (String nonSolid : Set.of("WATER", "LAVA", "FIRE", "SOUL_FIRE", "POWDER_SNOW",
                "SWEET_BERRY_BUSH", "CAMPFIRE", "SOUL_CAMPFIRE")) {
            Grid open = base();
            open.set(0, 20, 0, Material.STONE).set(0, 21, 0, Material.valueOf(nonSolid)).fill(0, 22, 22, 0, Material.AIR);
            assertEquals(21, find(open, emptyUnsafe).orElseThrow().y(), nonSolid + " passes without unsafe list");
            assertEquals(10, find(open, rules).orElseThrow().y(), nonSolid + " rejected by default unsafe list");
        }

        // Leaves of every type included in the defaults are covered individually.
        for (String leaf : Set.of("OAK_LEAVES", "SPRUCE_LEAVES", "BIRCH_LEAVES", "JUNGLE_LEAVES",
                "ACACIA_LEAVES", "DARK_OAK_LEAVES", "MANGROVE_LEAVES", "CHERRY_LEAVES", "AZALEA_LEAVES",
                "FLOWERING_AZALEA_LEAVES", "PALE_OAK_LEAVES")) {
            Grid leaves = base();
            leaves.set(0, 20, 0, Material.valueOf(leaf)).fill(0, 21, 22, 0, Material.AIR);
            assertEquals(10, find(leaves, rules).orElseThrow().y(), leaf + " rejected as ground");
        }
    }

    private static Grid base() {
        Grid grid = new Grid();
        grid.set(0, 9, 0, Material.STONE).fill(0, 10, 11, 0, Material.AIR);
        return grid;
    }

    @Test
    void unsafeMaterialListIsConfigurable() {
        Grid grid = base();
        grid.set(0, 20, 0, Material.GOLD_BLOCK).fill(0, 21, 22, 0, Material.AIR);
        assertEquals(21, find(grid, defaults()).orElseThrow().y(), "gold is safe by default");

        Rules goldUnsafe = new Rules(-64, 320, 127, Set.of(Material.GOLD_BLOCK), Set.of());
        assertEquals(10, find(grid, goldUnsafe).orElseThrow().y(), "configured unsafe material rejected");

        Grid cactus = new Grid();
        cactus.set(0, 10, 0, Material.CACTUS).fill(0, 11, 12, 0, Material.AIR);
        Rules everythingAllowed = new Rules(-64, 320, 127, Set.of(), Set.of());
        assertEquals(11, find(cactus, everythingAllowed).orElseThrow().y(),
                "an empty unsafe list allows cactus when it is solid ground");
        assertEquals(Optional.empty(), find(cactus, defaults()), "cactus rejected by default rules");
    }

    @Test
    void blacklistedBiomesAreRejected() {
        Rules rules = defaults();
        for (String biome : Set.of("minecraft:ocean", "minecraft:deep_ocean", "minecraft:cold_ocean",
                "minecraft:warm_ocean", "minecraft:frozen_ocean", "minecraft:deep_frozen_ocean")) {
            Grid grid = base().biome(0, 10, 0, biome);
            assertTrue(find(grid, rules).isEmpty(), biome + " must be rejected");
        }
        Grid plains = base().biome(0, 10, 0, "minecraft:plains");
        assertEquals(10, find(plains, rules).orElseThrow().y());

        // Custom namespace and bare path configuration both match.
        Grid volcano = base().biome(0, 10, 0, "mypack:volcano");
        assertTrue(find(volcano, new Rules(-64, 320, 127, Set.of(), Set.of("mypack:volcano"))).isEmpty());
        assertEquals(10, find(volcano, new Rules(-64, 320, 127, Set.of(), Set.of("ocean"))).orElseThrow().y());
        Grid ocean = base().biome(0, 10, 0, "minecraft:ocean");
        assertTrue(find(ocean, new Rules(-64, 320, 127, Set.of(), Set.of("ocean"))).isEmpty(),
                "bare 'ocean' config matches minecraft:ocean");
        assertEquals(10, find(ocean, new Rules(-64, 320, 127, Set.of(), Set.of("mypack:ocean"))).orElseThrow().y());

        assertTrue(SafetyInspector.isBlacklistedBiome("minecraft:ocean", Set.of("ocean")));
        assertFalse(SafetyInspector.isBlacklistedBiome(null, Set.of("ocean")));
        assertFalse(SafetyInspector.isBlacklistedBiome("minecraft:ocean", Set.of()));
    }

    @Test
    void netherSearchStaysBelowBedrockRoof() {
        Rules rules = defaults();
        // Safe spot above the roof at y=181 (ground at 180), and one below the roof at y=61.
        Grid grid = new Grid().nether(true).bounds(0, 256);
        grid.set(0, 180, 0, Material.NETHERRACK);
        grid.fill(0, 181, 182, 0, Material.AIR);
        grid.set(0, 60, 0, Material.NETHERRACK).fill(0, 61, 62, 0, Material.AIR);
        Optional<SafetyInspector.Spot> belowRoof = find(grid, rules);
        assertEquals(61, belowRoof.orElseThrow().y(), "roof spot never picked over the lower spot");
        assertTrue(grid.maxYQueried <= 128, "never inspects blocks above the roof: " + grid.maxYQueried);

        // Only a spot above the roof exists: the column is rejected.
        Grid roofOnly = new Grid().nether(true).bounds(0, 256);
        roofOnly.set(0, 180, 0, Material.NETHERRACK).fill(0, 181, 182, 0, Material.AIR);
        assertTrue(find(roofOnly, rules).isEmpty());
        assertTrue(roofOnly.maxYQueried <= 128, "max Y queried " + roofOnly.maxYQueried);

        // The scan starts at nether-max-y: ground at 126 gives feet at 127 (head 128).
        Grid atLimit = new Grid().nether(true).bounds(0, 256);
        atLimit.set(0, 126, 0, Material.NETHERRACK).fill(0, 127, 128, 0, Material.AIR);
        atLimit.set(0, 100, 0, Material.NETHERRACK).fill(0, 101, 102, 0, Material.AIR);
        assertEquals(127, find(atLimit, rules).orElseThrow().y());
        assertTrue(atLimit.maxYQueried <= 128);

        // Custom nether-max-y changes where the Nether scan starts.
        Rules lowerRoof = new Rules(-64, 320, 100, rules.unsafeMaterials(), rules.blacklistedBiomes());
        Grid lowerRoofGrid = new Grid().nether(true).bounds(0, 256);
        lowerRoofGrid.set(0, 110, 0, Material.NETHERRACK).fill(0, 111, 112, 0, Material.AIR);
        lowerRoofGrid.set(0, 60, 0, Material.NETHERRACK).fill(0, 61, 62, 0, Material.AIR);
        assertEquals(61, find(lowerRoofGrid, lowerRoof).orElseThrow().y());
        assertTrue(lowerRoofGrid.maxYQueried <= 101);

        // The same column in a non-Nether world is allowed above 127.
        Grid overworld = new Grid().nether(false).bounds(0, 256);
        overworld.set(0, 180, 0, Material.STONE).fill(0, 181, 182, 0, Material.AIR);
        assertEquals(181, find(overworld, rules).orElseThrow().y());
    }

    @Test
    void respectsWorldBuildHeightAndConfiguredLimits() {
        Rules rules = defaults();
        // World bounds 0..63: the top possible standing spot is y=62 with head at 63.
        Grid tall = new Grid().bounds(0, 64);
        tall.set(0, 61, 0, Material.STONE).fill(0, 62, 63, 0, Material.AIR);
        assertEquals(62, find(tall, rules).orElseThrow().y());

        // Solid through the build limit leaves no two-block room.
        Grid full = new Grid().bounds(0, 64).fill(0, 0, 63, 0, Material.STONE);
        assertTrue(find(full, rules).isEmpty(), "no room for feet and head at build limit");

        // Empty void column has no safe spot.
        Grid voidGrid = new Grid().bounds(0, 64);
        assertTrue(find(voidGrid, rules).isEmpty());

        // Configured min-y / max-y bound the scan.
        Grid limited = new Grid().bounds(-64, 320);
        limited.set(0, 30, 0, Material.STONE).fill(0, 31, 32, 0, Material.AIR);
        limited.set(0, 10, 0, Material.STONE).fill(0, 11, 12, 0, Material.AIR);
        Rules minTwenty = new Rules(20, 320, 127, rules.unsafeMaterials(), rules.blacklistedBiomes());
        assertEquals(31, find(limited, minTwenty).orElseThrow().y(), "spot below min-y ignored");
        Rules maxTwentyFive = new Rules(-64, 25, 127, rules.unsafeMaterials(), rules.blacklistedBiomes());
        assertEquals(11, find(limited, maxTwentyFive).orElseThrow().y(), "spot above max-y ignored");
        Rules tooNarrow = new Rules(5, 7, 7, rules.unsafeMaterials(), rules.blacklistedBiomes());
        // maxY 7 means feet can be at most 7; ground at 6 air etc. No ground below 6 in range.
        assertTrue(find(limited, tooNarrow).isEmpty());
    }

    @Test
    void minHeightGroundFloorIsRespected() {
        Grid ground = new Grid().bounds(0, 64);
        ground.set(0, 0, 0, Material.STONE).fill(0, 1, 2, 0, Material.AIR);
        // Lowest feet position is minHeight+1 = 1, standing on the bedrock layer at y=0.
        assertEquals(1, find(ground, defaults()).orElseThrow().y());

        // A ground block below the world minimum is out of bounds and never inspected.
        Grid below = new Grid().bounds(0, 64);
        below.set(0, -5, 0, Material.STONE).fill(0, -4, -3, 0, Material.AIR);
        assertTrue(find(below, defaults()).isEmpty());
        assertTrue(below.maxYQueried >= 0);
    }
}
