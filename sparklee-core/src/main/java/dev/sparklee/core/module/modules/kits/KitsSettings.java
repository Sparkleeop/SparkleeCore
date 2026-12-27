package dev.sparklee.core.module.modules.kits;

import java.util.Objects;

/**
 * Top-level module settings from the {@code settings} section of
 * {@code features/kits.yml}.
 *
 * @param shortCommands    whether {@code /kit <name>} claims directly
 * @param firstJoinKit     kit id given once to first-time joining players, or empty
 * @param dropOnFull       default full-inventory behavior when a kit does not override it
 * @param menusFolder      folder under the plugin data folder holding menu YAML files
 * @param mainMenu         menu id opened by {@code /kit} and {@code /kits}
 */
public record KitsSettings(
        boolean shortCommands, String firstJoinKit, boolean dropOnFull, String menusFolder, String mainMenu) {

    public KitsSettings {
        firstJoinKit = firstJoinKit == null ? "" : firstJoinKit.trim();
        menusFolder = menusFolder == null || menusFolder.isBlank() ? "kits" : menusFolder.trim();
        mainMenu = mainMenu == null || mainMenu.isBlank() ? "main" : mainMenu.trim();
        Objects.requireNonNull(firstJoinKit, "firstJoinKit");
    }

    public static KitsSettings builtIn() {
        return new KitsSettings(true, "", false, "kits", "main");
    }
}
