package dev.sparklee.core.module.modules.auctionhouse;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Configurable rules that prevent disallowed items from being listed. */
public record BlacklistSettings(
        boolean enabled,
        Set<String> materials,
        List<String> nameContains,
        List<String> loreContains,
        Set<String> enchantments,
        List<String> nbtKeys,
        boolean blockContainerContents,
        boolean checkContainerContents) {

    public static final Set<String> DEFAULT_MATERIALS = Set.of(
            "BEDROCK", "BARRIER", "COMMAND_BLOCK", "CHAIN_COMMAND_BLOCK", "REPEATING_COMMAND_BLOCK",
            "STRUCTURE_BLOCK", "STRUCTURE_VOID", "JIGSAW", "DEBUG_STICK", "LIGHT");

    public static final List<String> DEFAULT_NBT_KEYS = List.of("spawnedEntity", "command", "BlockEntityTag");

    public BlacklistSettings {
        materials = materials == null ? Set.of() : materials.stream()
                .filter(value -> value != null && !value.isBlank())
                .map(value -> value.trim().toUpperCase(Locale.ROOT)).collect(java.util.stream.Collectors.toUnmodifiableSet());
        nameContains = normalizeList(nameContains);
        loreContains = normalizeList(loreContains);
        enchantments = enchantments == null ? Set.of() : enchantments.stream()
                .filter(value -> value != null && !value.isBlank())
                .map(value -> value.trim().toLowerCase(Locale.ROOT)).collect(java.util.stream.Collectors.toUnmodifiableSet());
        nbtKeys = normalizeList(nbtKeys);
    }

    public static BlacklistSettings defaults() {
        return new BlacklistSettings(true, DEFAULT_MATERIALS, List.of(), List.of(), Set.of(),
                DEFAULT_NBT_KEYS, false, true);
    }

    public static BlacklistSettings disabled() {
        return new BlacklistSettings(false, Set.of(), List.of(), List.of(), Set.of(), List.of(), false, true);
    }

    private static List<String> normalizeList(List<String> values) {
        return values == null ? List.of() : values.stream()
                .filter(value -> value != null && !value.isBlank())
                .map(value -> value.trim().toLowerCase(Locale.ROOT)).toList();
    }
}
