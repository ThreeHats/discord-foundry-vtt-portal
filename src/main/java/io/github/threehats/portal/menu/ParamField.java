package io.github.threehats.portal.menu;

import io.github.threehats.portal.capability.FieldKind;
import io.github.threehats.portal.format.Modals;
import io.github.threehats.portal.interaction.AttachmentInput;

import java.util.List;
import java.util.Objects;

/**
 * One input that the menu collects for a capability.
 *
 * <p>{@link RegistryCatalog} builds the fields of a real capability. The static factories
 * other than {@link #pickMany} serve the tests.
 *
 * @param name      the wire name that the executor sends to the relay
 * @param kind      how the menu collects the value
 * @param label     the text above the input. Discord holds 45 characters, and
 *                  {@link io.github.threehats.portal.menu.FormBuilder} cuts a longer one
 * @param required  true when the relay rejects the call without the value
 * @param choices   the options of a {@link FieldKind#CHOICE}, {@link FieldKind#MULTI} or
 *                  {@link FieldKind#SUGGEST} field, else an empty list
 * @param source    the picker feed of a {@link FieldKind#PICK} or {@link FieldKind#PICK_MANY}
 *                  field, for example {@code actor.items}, else null
 * @param group     the wire name of the JSON object that this field fills one key of, or of
 *                  the suggested value that this field gives, else null
 * @param groupRequired true when the user must fill at least one field of that group
 * @param min       the smallest number that a {@link FieldKind#NUMBER} field accepts, or null
 * @param max       the largest number that a {@link FieldKind#NUMBER} field accepts, or null
 */
public record ParamField(
        String name,
        FieldKind kind,
        String label,
        boolean required,
        List<Modals.Choice> choices,
        String source,
        String group,
        boolean groupRequired,
        Double min,
        Double max) {

    public ParamField {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(kind, "kind");
        if (name.isBlank()) {
            throw new IllegalArgumentException("A parameter needs a name.");
        }
        choices = choices == null ? List.of() : List.copyOf(choices);
        label = label == null || label.isBlank() ? name : label;
        source = source == null || source.isBlank() ? null : source;
        group = group == null || group.isBlank() ? null : group;
        if (!kind.inModal() && source == null) {
            throw new IllegalArgumentException("Picker parameter " + name + " names no source.");
        }
        if ((kind == FieldKind.CHOICE || kind == FieldKind.MULTI || kind == FieldKind.SUGGEST)
                && choices.isEmpty()) {
            throw new IllegalArgumentException("Choice parameter " + name + " holds no option.");
        }
    }

    /** A field that fills no key of a JSON object and has no number limits. */
    public ParamField(String name, FieldKind kind, String label, boolean required,
                      List<Modals.Choice> choices, String source) {
        this(name, kind, label, required, choices, source, null, false, null, null);
    }

    /** A number input that fills one key of a JSON object. */
    public static ParamField objectKey(String name, String label, String group, boolean groupRequired,
                                       Double min, Double max) {
        return new ParamField(name, FieldKind.NUMBER, label, false, List.of(), null,
                group, groupRequired, min, max);
    }

    /** A short text input. */
    public static ParamField text(String name, String label, boolean required) {
        return new ParamField(name, FieldKind.TEXT, label, required, List.of(), null);
    }

    /** A text input that the menu parses as a number. */
    public static ParamField number(String name, String label, boolean required) {
        return new ParamField(name, FieldKind.NUMBER, label, required, List.of(), null);
    }

    /** A select menu over a fixed list. */
    public static ParamField choice(String name, String label, boolean required, List<Modals.Choice> choices) {
        return new ParamField(name, FieldKind.CHOICE, label, required, choices, null);
    }

    /** A select menu over a fixed list that takes more than one value. */
    public static ParamField multi(String name, String label, boolean required, List<Modals.Choice> choices) {
        return new ParamField(name, FieldKind.MULTI, label, required, choices, null);
    }

    /** A Yes or No select menu. */
    public static ParamField bool(String name, String label, boolean required) {
        return new ParamField(name, FieldKind.BOOL, label, required, List.of(), null);
    }

    /** A paged picker over a named feed. */
    public static ParamField pick(String name, String label, boolean required, String source) {
        return new ParamField(name, FieldKind.PICK, label, required, List.of(), source);
    }

    /** A paged picker over a named feed that collects more than one pick. */
    public static ParamField pickMany(String name, String label, String source) {
        return new ParamField(name, FieldKind.PICK_MANY, label, true, List.of(), source);
    }

    /** True when a modal collects this field. */
    public boolean inModal() {
        return kind.inModal();
    }

    /**
     * The label of one choice, or the raw value when the list does not hold it.
     *
     * <p>A {@link FieldKind#MULTI} or {@link FieldKind#PICK_MANY} value is a JSON array, thus
     * the answer is the label of each picked value, joined with commas.
     */
    public String labelOf(String value) {
        if (kind == FieldKind.ATTACHMENT) {
            AttachmentInput.Attachment file = AttachmentInput.Attachment.fromJson(value);
            if (file != null) {
                return file.filename();
            }
        }
        if (kind.takesList()) {
            List<String> picked = FormBuilder.picked(value);
            if (!picked.isEmpty()) {
                return String.join(", ", picked.stream().map(this::choiceLabel).toList());
            }
        }
        return choiceLabel(value);
    }

    private String choiceLabel(String value) {
        for (Modals.Choice choice : choices) {
            if (choice.value().equals(value)) {
                return choice.label();
            }
        }
        return value;
    }
}
