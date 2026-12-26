package dev.sparklee.core.text;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns legacy colour codes into MiniMessage tags so one template can mix
 * MiniMessage ({@code <red>}), legacy ampersand codes ({@code &a}, {@code §a})
 * and hex ({@code &#RRGGBB}) in the same message.
 *
 * <p>Rules, deliberately small:
 *
 * <ul>
 *   <li>{@code &#RRGGBB} becomes {@code <#RRGGBB>} (exactly six hex digits).</li>
 *   <li>{@code &0}..{@code &f} and {@code §0}..{@code §f} become the matching
 *       named colour tag ({@code &a} is {@code <green>}).</li>
 *   <li>{@code &k}, {@code &l}, {@code &m}, {@code &n}, {@code &o} become the
 *       matching decoration tags and {@code &r} becomes {@code <reset>}.</li>
 *   <li>Anything else, including a lone {@code &}, is left alone. Existing
 *       MiniMessage tags are not touched.</li>
 * </ul>
 */
public final class TextFormat {

    private static final Pattern LEGACY = Pattern.compile(
            "([&\u00a7])(?:#([0-9a-fA-F]{6})(?![0-9a-fA-F])|([0-9a-fA-Fk-oK-OrR]))");

    private TextFormat() {
    }

    /**
     * @param input raw template text; {@code null} is treated as empty
     * @return the same text with legacy codes rewritten as MiniMessage tags
     */
    public static String toMiniMessage(String input) {
        if (input == null || input.isEmpty()) {
            return "";
        }
        Matcher matcher = LEGACY.matcher(input);
        StringBuilder out = new StringBuilder(input.length() + 16);
        while (matcher.find()) {
            String replacement;
            if (matcher.group(2) != null) {
                replacement = "<#" + matcher.group(2) + ">";
            } else {
                replacement = "<" + tag(matcher.group(3).toLowerCase(Locale.ROOT)) + ">";
            }
            matcher.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private static String tag(String code) {
        return switch (code) {
            case "0" -> "black";
            case "1" -> "dark_blue";
            case "2" -> "dark_green";
            case "3" -> "dark_aqua";
            case "4" -> "dark_red";
            case "5" -> "dark_purple";
            case "6" -> "gold";
            case "7" -> "gray";
            case "8" -> "dark_gray";
            case "9" -> "blue";
            case "a" -> "green";
            case "b" -> "aqua";
            case "c" -> "red";
            case "d" -> "light_purple";
            case "e" -> "yellow";
            case "f" -> "white";
            case "k" -> "obfuscated";
            case "l" -> "bold";
            case "m" -> "strikethrough";
            case "n" -> "underlined";
            case "o" -> "italic";
            case "r" -> "reset";
            default -> throw new IllegalArgumentException("unexpected legacy colour code: " + code);
        };
    }
}
