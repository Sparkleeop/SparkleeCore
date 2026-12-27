package dev.sparklee.core.module.modules.kits;

import dev.sparklee.core.text.TextService;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import org.bukkit.entity.Player;

/**
 * Evaluates configured claim requirements. Placeholder requirements compare a
 * PlaceholderAPI placeholder value (for example {@code %player_level%}) with
 * the configured expected value. Comparisons are numeric when both sides parse
 * as numbers; equality/inequality also work for plain text. An unresolved
 * placeholder (no PlaceholderAPI or unknown placeholder) never passes a
 * requirement. Requirements marked {@code one-time} are skipped once the
 * player has a stored claim row for the kit.
 */
public final class KitRequirements {

    /**
     * Result of checking a requirement list.
     *
     * @param met     whether every active requirement passed
     * @param failed  the first failing requirement, or null when met
     * @param detail  configured deny message or requirement display, or null when met
     * @param actual  expanded value of the failing requirement, or null when met
     */
    public record Outcome(boolean met, KitRequirement failed, String detail, String actual) {

        public static Outcome pass() {
            return new Outcome(true, null, null, null);
        }

        public static Outcome fail(KitRequirement failed, String actual) {
            String detail = failed.message() != null && !failed.message().isBlank()
                    ? failed.message()
                    : failed.display();
            return new Outcome(false, failed, detail, actual == null ? "" : actual);
        }
    }

    private KitRequirements() {
    }

    public static Outcome check(
            List<KitRequirement> requirements, boolean alreadyClaimed, Player player, TextService text) {
        Objects.requireNonNull(requirements, "requirements");
        Objects.requireNonNull(player, "player");
        for (KitRequirement requirement : requirements) {
            if (alreadyClaimed && requirement.oneTime()) {
                continue;
            }
            String expanded = text == null
                    ? requirement.expression()
                    : text.applyPlaceholders(player, requirement.expression());
            String actual = expanded == null ? "" : expanded.trim();
            if (actual.isEmpty() || actual.equals(requirement.expression().trim())) {
                return Outcome.fail(requirement, actual);
            }
            if (!passes(requirement, actual)) {
                return Outcome.fail(requirement, actual);
            }
        }
        return Outcome.pass();
    }

    static boolean passes(KitRequirement requirement, String actual) {
        String operator = requirement.operator();
        String expected = requirement.expected();
        Double left = parseNumber(actual);
        Double right = parseNumber(expected);
        if (left != null && right != null) {
            int cmp = Double.compare(left, right);
            return switch (operator) {
                case ">=" -> cmp >= 0;
                case "<=" -> cmp <= 0;
                case ">" -> cmp > 0;
                case "<" -> cmp < 0;
                case "==" -> cmp == 0;
                case "!=" -> cmp != 0;
                default -> false;
            };
        }
        boolean equals = actual.equalsIgnoreCase(expected);
        return switch (operator) {
            case "==" -> equals;
            case "!=" -> !equals;
            default -> false;
        };
    }

    private static Double parseNumber(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        try {
            double value = Double.parseDouble(trimmed);
            return Double.isFinite(value) ? value : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    /** Short description of the first failed requirement for displays, e.g. {@code %player_level% >= 10}. */
    public static String describeFailure(Outcome outcome) {
        if (outcome == null || outcome.met() || outcome.failed() == null) {
            return "";
        }
        return outcome.failed().display();
    }

    /** Lowercase helper for matching requirement text in messages. */
    static String lower(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT);
    }
}
