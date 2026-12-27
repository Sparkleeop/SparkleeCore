package dev.sparklee.core.module.modules.kits;

import java.util.List;
import java.util.Objects;

/**
 * One configured menu item. Either a kit reference (rendered using the kit's
 * current display state) or a static button that opens another menu/page, runs
 * commands or closes the menu.
 */
public record KitMenuItem(
        Integer slot,
        String kitId,
        KitIcon icon,
        Action action,
        String targetMenu,
        Integer targetPage,
        List<String> commands,
        boolean runAsPlayer,
        String permission) {

    public enum Action {
        KIT,
        CLAIM,
        PREVIEW,
        OPEN_MENU,
        PREV_PAGE,
        NEXT_PAGE,
        PAGE,
        RUN_COMMAND,
        CLOSE,
        NONE;

        public static Action fromKey(String raw) {
            if (raw == null) {
                return null;
            }
            String key = raw.trim().toLowerCase(java.util.Locale.ROOT).replace('_', '-');
            return switch (key) {
                case "kit", "kit-item" -> KIT;
                case "claim", "claim-kit" -> CLAIM;
                case "preview", "preview-kit" -> PREVIEW;
                case "open-menu", "menu" -> OPEN_MENU;
                case "prev-page", "previous-page", "prev" -> PREV_PAGE;
                case "next-page", "next" -> NEXT_PAGE;
                case "page", "open-page" -> PAGE;
                case "run-command", "command", "run" -> RUN_COMMAND;
                case "close" -> CLOSE;
                case "none", "static" -> NONE;
                default -> null;
            };
        }
    }

    public KitMenuItem {
        kitId = kitId == null ? null : kitId.trim().toLowerCase(java.util.Locale.ROOT);
        action = action == null ? Action.NONE : action;
        targetMenu = targetMenu == null ? null : targetMenu.trim().toLowerCase(java.util.Locale.ROOT);
        commands = commands == null ? List.of() : List.copyOf(commands);
        permission = permission == null ? "" : permission.trim();
        Objects.requireNonNull(action, "action");
        if (kitId == null && icon == null) {
            throw new IllegalArgumentException("static menu item needs an icon material");
        }
        if (kitId == null && slot == null) {
            throw new IllegalArgumentException("static menu item needs a slot");
        }
    }

    public boolean isKitItem() {
        return kitId != null;
    }
}
