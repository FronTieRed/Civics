package dev.fosse.civics.ui;

import java.util.List;

/** One input of an {@link Screen.InputScreen}. Labels are already-translated text. */
public sealed interface Field permits Field.TextField, Field.NumberField, Field.ChoiceField, Field.ToggleField {

    String label();

    /** Free text. {@code maxLength <= 0} means no limit; {@code multiline} lets Java players type several lines. */
    record TextField(String label, String placeholder, int maxLength, boolean multiline) implements Field {}

    /**
     * A whole number in [min, max]. {@code all}: {@code max} means "everything" (all diamonds held, all money), so
     * the amount entry offers a one-step way to pick it (E§9).
     */
    record NumberField(String label, int min, int max, int step, int initial, boolean all) implements Field {
        public NumberField {
            if (min > max) {
                throw new IllegalArgumentException("min > max");
            }
            step = Math.max(1, step);
            initial = Math.clamp(initial, min, max);
        }

        public NumberField(String label, int min, int max, int step, int initial) {
            this(label, min, max, step, initial, false);
        }

        public int clamp(int value) {
            return Math.clamp(value, min, max);
        }
    }

    record ChoiceField(String label, List<String> options, int initial) implements Field {
        public ChoiceField {
            options = List.copyOf(options);
            if (options.isEmpty()) {
                throw new IllegalArgumentException("no options");
            }
            initial = Math.clamp(initial, 0, options.size() - 1);
        }
    }

    record ToggleField(String label, boolean initial) implements Field {}
}
