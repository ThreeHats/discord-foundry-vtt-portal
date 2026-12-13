package io.github.threehats.portal.format;

import net.dv8tion.jda.api.components.ModalTopLevelComponent;
import net.dv8tion.jda.api.components.label.Label;
import net.dv8tion.jda.api.components.selections.SelectMenu;
import net.dv8tion.jda.api.components.selections.SelectOption;
import net.dv8tion.jda.api.components.selections.StringSelectMenu;
import net.dv8tion.jda.api.components.textinput.TextInput;
import net.dv8tion.jda.api.components.textinput.TextInputStyle;
import net.dv8tion.jda.api.modals.Modal;

import java.util.ArrayList;
import java.util.List;

/**
 * Helpers for modal components. JDA 6 wraps each modal input in a {@link Label}.
 *
 * <p>A label holds a text input or a select menu. Therefore a modal can collect an enum
 * value or a boolean value in one step, and the bot does not need a click chain.
 *
 * <p>Two Discord limits apply. One select menu holds at most {@value #MAX_OPTIONS}
 * options. One modal holds at most {@value #MAX_COMPONENTS} top level components.
 * Each factory below rejects a value above the limit. Page the list or move the extra
 * parameters to a second modal.
 *
 * <p>Read the answers back with {@code BotModalInteraction.getValue} for one value, or
 * with {@code BotModalInteraction.getValues} for a multi select.
 */
public final class Modals {

    /** Discord accepts at most this many options in one select menu. */
    public static final int MAX_OPTIONS = SelectMenu.OPTIONS_MAX_AMOUNT;

    /** Discord accepts at most this many top level components in one modal. */
    public static final int MAX_COMPONENTS = Modal.MAX_COMPONENTS;

    /** The value that the Yes option of {@link #bool} sends. */
    public static final String TRUE = "true";

    /** The value that the No option of {@link #bool} sends. */
    public static final String FALSE = "false";

    private Modals() {}

    /**
     * One option of a select menu.
     *
     * @param value       the text that the handler reads back and sends to the relay
     * @param label       the text that the user sees
     * @param description a second line under the label, or null
     */
    public record Choice(String value, String label, String description) {
        public Choice(String value, String label) {
            this(value, label, null);
        }

        public static Choice of(String value, String label) {
            return new Choice(value, label, null);
        }

        public static Choice of(String value, String label, String description) {
            return new Choice(value, label, description);
        }
    }

    public static Label field(String id, String label, TextInputStyle style, boolean required) {
        return field(id, label, style, required, 0);
    }

    /** A required one-line field of at most {@code maxLength} characters that opens with {@code value} in it. */
    public static Label prefilled(String id, String label, String value, int maxLength) {
        return Label.of(label, TextInput.create(id, TextInputStyle.SHORT).setRequired(true)
            .setMaxLength(maxLength).setValue(value).build());
    }

    public static Label field(String id, String label, TextInputStyle style, boolean required, int maxLength) {
        TextInput.Builder b = TextInput.create(id, style).setRequired(required);
        if (maxLength > 0) b.setMaxLength(maxLength);
        return Label.of(label, b.build());
    }

    /**
     * Builds a select menu that takes one choice.
     *
     * @throws IllegalArgumentException if the list is empty or holds more than {@value #MAX_OPTIONS} options
     */
    public static Label select(String id, String label, List<Choice> choices, boolean required) {
        return select(id, label, null, choices, required);
    }

    /**
     * Builds a select menu that takes one choice and shows a placeholder.
     *
     * @throws IllegalArgumentException if the list is empty or holds more than {@value #MAX_OPTIONS} options
     */
    public static Label select(String id, String label, String placeholder, List<Choice> choices, boolean required) {
        StringSelectMenu menu = menu(id, placeholder, choices)
            .setMinValues(required ? 1 : 0)
            .setMaxValues(1)
            .setRequired(required)
            .build();
        return Label.of(label, menu);
    }

    /**
     * Builds a select menu that takes more than one choice.
     *
     * <p>The method lowers {@code max} to the number of options, because Discord rejects a
     * maximum above the option count. A minimum above 0 makes the field mandatory.
     *
     * @param min the smallest number of choices, 0 or more
     * @param max the largest number of choices, 1 or more
     * @throws IllegalArgumentException if the list is empty, holds more than {@value #MAX_OPTIONS}
     *         options, or the range is not valid
     */
    public static Label multiSelect(String id, String label, List<Choice> choices, int min, int max) {
        return multiSelect(id, label, null, choices, min, max);
    }

    /**
     * Builds a select menu that takes more than one choice and shows a placeholder.
     *
     * @see #multiSelect(String, String, List, int, int)
     */
    public static Label multiSelect(String id, String label, String placeholder,
                                    List<Choice> choices, int min, int max) {
        StringSelectMenu.Builder builder = menu(id, placeholder, choices);
        if (min < 0) {
            throw new IllegalArgumentException("Select " + id + " has a minimum below 0.");
        }
        if (max < 1) {
            throw new IllegalArgumentException("Select " + id + " has a maximum below 1.");
        }
        if (min > max) {
            throw new IllegalArgumentException(
                "Select " + id + " has a minimum of " + min + " above its maximum of " + max + ".");
        }
        int count = builder.getOptions().size();
        int upper = Math.min(max, count);
        int lower = Math.min(min, upper);
        StringSelectMenu menu = builder.setRequiredRange(lower, upper).setRequired(lower > 0).build();
        return Label.of(label, menu);
    }

    /**
     * Builds a Yes or No select menu.
     *
     * <p>A modal holds no checkbox. Therefore a boolean parameter becomes a select menu of
     * two options. The Yes option sends {@value #TRUE} and the No option sends
     * {@value #FALSE}. Read the answer back with {@code BotModalInteraction.getBoolean}.
     */
    public static Label bool(String id, String label, boolean required) {
        return bool(id, label, required, null);
    }

    /**
     * Builds a Yes or No select menu and marks one option as the start value.
     *
     * @param preset the option that Discord shows as selected, or null for no start value
     * @see #bool(String, String, boolean)
     */
    public static Label bool(String id, String label, boolean required, Boolean preset) {
        StringSelectMenu.Builder builder = menu(id, null, List.of(Choice.of(TRUE, "Yes"), Choice.of(FALSE, "No")))
            .setMinValues(required ? 1 : 0)
            .setMaxValues(1)
            .setRequired(required);
        if (preset != null) builder.setDefaultValues(preset ? TRUE : FALSE);
        return Label.of(label, builder.build());
    }

    /**
     * Builds a modal and applies the Discord limit of {@value #MAX_COMPONENTS} components.
     *
     * @throws IllegalArgumentException if the modal holds no component or too many components
     */
    public static Modal modal(String id, String title, ModalTopLevelComponent... components) {
        if (components == null || components.length == 0) {
            throw new IllegalArgumentException("Modal " + id + " holds no component.");
        }
        if (components.length > MAX_COMPONENTS) {
            throw new IllegalArgumentException(
                "Modal " + id + " holds " + components.length + " components. Discord accepts "
                    + MAX_COMPONENTS + ". Move the extra parameters to a second modal.");
        }
        return Modal.create(id, title).addComponents(components).build();
    }

    private static StringSelectMenu.Builder menu(String id, String placeholder, List<Choice> choices) {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("A select menu needs an id.");
        }
        if (choices == null || choices.isEmpty()) {
            throw new IllegalArgumentException("Select " + id + " holds no option.");
        }
        if (choices.size() > MAX_OPTIONS) {
            throw new IllegalArgumentException(
                "Select " + id + " holds " + choices.size() + " options. Discord accepts "
                    + MAX_OPTIONS + ". Page the list or filter it first.");
        }
        List<SelectOption> options = new ArrayList<>(choices.size());
        for (Choice choice : choices) {
            SelectOption option = SelectOption.of(choice.label(), choice.value());
            if (choice.description() != null && !choice.description().isBlank()) {
                option = option.withDescription(cut(choice.description(), SelectOption.DESCRIPTION_MAX_LENGTH));
            }
            options.add(option);
        }
        StringSelectMenu.Builder builder = StringSelectMenu.create(id).addOptions(options);
        if (placeholder != null && !placeholder.isBlank()) builder.setPlaceholder(placeholder);
        return builder;
    }

    private static String cut(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max - 1) + "…";
    }
}
