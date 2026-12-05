package dev.fosse.civics.ui;

import java.util.List;
import java.util.function.Consumer;

/**
 * One menu screen, defined once and rendered as a chest (Java) or a Cumulus form (Bedrock) with the same
 * options in the same order. Every string is already-translated legacy (section-sign) text from
 * {@code Messages.plain}.
 */
public sealed interface Screen
        permits Screen.ListScreen, Screen.ConfirmScreen, Screen.InputScreen, Screen.TextScreen {

    /** Title, body text and buttons. {@code back} is null only for the main menu. */
    record ListScreen(String title, String body, List<Button> buttons, Runnable back) implements Screen {
        public ListScreen {
            buttons = List.copyOf(buttons);
        }
    }

    /** A yes/no question. {@code yes} / {@code no} may be null for the default words. */
    record ConfirmScreen(String title, String body, String yes, String no, Runnable onYes, Runnable onNo)
            implements Screen {}

    /**
     * Fields asked in order. {@code onSubmit} receives one value per field: String (text), Integer (number),
     * Integer index (choice), Boolean (toggle).
     */
    record InputScreen(String title, List<Field> fields, Consumer<List<Object>> onSubmit, Runnable onCancel)
            implements Screen {
        public InputScreen {
            fields = List.copyOf(fields);
        }
    }

    /** Long read-only text. {@code back} may be null. */
    record TextScreen(String title, List<String> pages, Runnable back) implements Screen {
        public TextScreen {
            pages = List.copyOf(pages);
        }
    }
}
