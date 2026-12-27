package dev.sparklee.core.module.modules.kits;

import java.util.Objects;
import java.util.Set;

/**
 * One configured claim requirement. The supported form is a PlaceholderAPI
 * comparison such as {@code %player_level% >= 10}. A requirement marked
 * {@code one-time} is only checked while the player has no stored claim row
 * for the kit ("held only when not yet claimed").
 *
 * @param expression placeholder token (for example {@code %player_level%})
 * @param operator   one of {@code >= <= > < == != =}
 * @param expected   right-hand value, compared numerically when both sides parse
 * @param oneTime    skip this requirement once the player has a claim row
 * @param message    optional deny message template; null uses the generic message
 * @param raw        original expression for display and editing
 */
public record KitRequirement(
        String expression, String operator, String expected, boolean oneTime, String message, String raw) {

    public static final Set<String> OPERATORS = Set.of(">=", "<=", "==", "!=", "=", ">", "<");

    public KitRequirement {
        expression = Objects.requireNonNull(expression, "expression").trim();
        operator = normalizeOperator(operator);
        expected = Objects.requireNonNull(expected, "expected").trim();
        if (expression.isEmpty()) {
            throw new IllegalArgumentException("requirement placeholder must not be blank");
        }
        if (!OPERATORS.contains(operator)) {
            throw new IllegalArgumentException("unsupported requirement operator '" + operator + "'");
        }
        if (expected.isEmpty()) {
            throw new IllegalArgumentException("requirement value must not be blank");
        }
        if (raw == null || raw.isBlank()) {
            raw = describe(expression, operator, expected);
        }
    }

    public static String normalizeOperator(String operator) {
        if (operator == null) {
            return "";
        }
        String trimmed = operator.trim();
        return trimmed.equals("=") ? "==" : trimmed;
    }

    public static String describe(String expression, String operator, String expected) {
        return expression + " " + normalizeOperator(operator) + " " + expected;
    }

    /** Display text, optionally prefixed to show that this requirement is one-time. */
    public String display() {
        return (oneTime ? "[one-time] " : "") + describe(expression, operator, expected);
    }
}
