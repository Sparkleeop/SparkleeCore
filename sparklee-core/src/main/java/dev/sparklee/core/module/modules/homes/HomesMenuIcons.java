package dev.sparklee.core.module.modules.homes;

import java.util.Objects;
import org.bukkit.Material;

/**
 * Maps menu entry kinds to configured materials and message keys. Pure static
 * mapping so slot colors and labels can be tested without a running server.
 */
public final class HomesMenuIcons {

    private HomesMenuIcons() {
    }

    /** Material configured for the entry's kind. */
    public static Material material(HomesConfig config, HomesMenu.Kind kind) {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(kind, "kind");
        HomesConfig.MenuConfig menu = config.menu();
        return switch (kind) {
            case FILLER -> menu.filler();
            case NEW_HOME -> menu.newHome();
            case NEW_HOME_INDICATOR -> menu.newHomeIndicator();
            case PRIMARY_HOME -> menu.primaryBed();
            case HOME, EMPTY -> menu.bed();
            case PRIMARY_DYE -> menu.primaryDye();
            case OTHER_DYE -> menu.otherDye();
            case PREVIOUS_PAGE -> menu.previousPage();
            case NEXT_PAGE -> menu.nextPage();
        };
    }

    /** Language key for the entry's display name. */
    public static String nameKey(HomesMenu.Kind kind) {
        Objects.requireNonNull(kind, "kind");
        return switch (kind) {
            case FILLER -> "menu.filler-name";
            case NEW_HOME -> "menu.new-home-name";
            case NEW_HOME_INDICATOR -> "menu.new-home-indicator-name";
            case PRIMARY_HOME -> "menu.primary-bed-name";
            case HOME -> "menu.bed-name";
            case EMPTY -> "menu.empty-name";
            case PRIMARY_DYE -> "menu.primary-dye-name";
            case OTHER_DYE -> "menu.other-dye-name";
            case PREVIOUS_PAGE -> "menu.previous-page-name";
            case NEXT_PAGE -> "menu.next-page-name";
        };
    }

    /** Language key for the entry's lore, or {@code null} when it has none. */
    public static String loreKey(HomesMenu.Kind kind) {
        Objects.requireNonNull(kind, "kind");
        return switch (kind) {
            case NEW_HOME -> "menu.new-home-lore";
            case PRIMARY_HOME -> "menu.primary-bed-lore";
            case HOME -> "menu.bed-lore";
            case EMPTY -> "menu.empty-lore";
            case PREVIOUS_PAGE -> "menu.previous-page-lore";
            case NEXT_PAGE -> "menu.next-page-lore";
            case FILLER, NEW_HOME_INDICATOR, PRIMARY_DYE, OTHER_DYE -> null;
        };
    }
}
