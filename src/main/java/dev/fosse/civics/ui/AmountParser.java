package dev.fosse.civics.ui;

import dev.fosse.civics.ui.Field.NumberField;
import java.util.OptionalLong;

/**
 * Typed amounts (E§9): a Bedrock player types a number when a range is too large for a slider. Only a clean whole
 * number is accepted: surrounding spaces are trimmed, anything else (signs, decimals, letters, non-ASCII digits,
 * overflow) is refused.
 */
public final class AmountParser {
    /** Ranges of more steps than this are typed (Bedrock) or use the amount picker (Java). */
    public static final int MAX_STEPS = 100;
    /** Longest digit string that can never overflow a long. */
    private static final int MAX_DIGITS = 18;

    private AmountParser() {}

    /** The value of {@code text} when it is ASCII digits only (after trimming) and within [min, max]. */
    public static OptionalLong parse(String text, long min, long max) {
        if (text == null) {
            return OptionalLong.empty();
        }
        String s = text.strip();
        if (s.isEmpty() || s.length() > MAX_DIGITS) {
            return OptionalLong.empty();
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') {
                return OptionalLong.empty();
            }
        }
        long value = Long.parseLong(s);
        return value >= min && value <= max ? OptionalLong.of(value) : OptionalLong.empty();
    }

    /** True when the field has more than {@link #MAX_STEPS} steps: typed on Bedrock, amount picker on Java. */
    public static boolean typed(NumberField f) {
        return ((long) f.max() - f.min()) / f.step() > MAX_STEPS;
    }
}
