package dev.sparklee.core.module.modules.economy;

/** Amount parsing and validation shared by the economy commands and providers. */
final class Amounts {

    /** Largest amount a command or config may use; keeps balances in a sane range. */
    static final double MAX = 1_000_000_000_000.0;

    private Amounts() {
    }

    static boolean isPositive(double amount) {
        return Double.isFinite(amount) && amount > 0 && amount <= MAX;
    }

    static boolean isNonNegative(double amount) {
        return Double.isFinite(amount) && amount >= 0 && amount <= MAX;
    }

    static double requirePositive(double amount) {
        if (!isPositive(amount)) {
            throw new IllegalArgumentException("amount must be a positive number no greater than " + MAX);
        }
        return amount;
    }

    static double requireNonNegative(double amount) {
        if (!isNonNegative(amount)) {
            throw new IllegalArgumentException("amount must be zero or a positive number no greater than " + MAX);
        }
        return amount;
    }

    /**
     * Parses a plain command amount: digits with an optional decimal part.
     *
     * @return the amount, or {@code null} when it is not a valid positive
     *         amount (or zero or more when {@code allowZero} is set)
     */
    static Double parse(String raw, boolean allowZero) {
        if (raw == null) {
            return null;
        }
        String text = raw.trim();
        if (!text.matches("\\d+(\\.\\d+)?")) {
            return null;
        }
        try {
            double value = Double.parseDouble(text);
            boolean valid = allowZero ? isNonNegative(value) : isPositive(value);
            return valid ? value : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
