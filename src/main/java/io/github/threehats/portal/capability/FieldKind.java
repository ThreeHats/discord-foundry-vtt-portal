package io.github.threehats.portal.capability;

/**
 * How the menu collects one form field.
 *
 * <p>JDA 6 puts a select menu inside a modal, so a choice and a boolean each
 * need one step, not a click chain. A list that grows past 25 options goes to a
 * paged picker, which runs before the modal.
 */
public enum FieldKind {

    /** A text input. */
    TEXT,
    /** A text input that must hold a number. */
    NUMBER,
    /** A select menu built from a named choice list. */
    CHOICE,
    /** A Yes and No select menu. */
    BOOL,
    /** A select menu that takes more than one value, built from a named picker feed. */
    MULTI,
    /**
     * A select menu of suggested values from a named choice list, with an "Other" choice.
     * A text input beside it takes a value that the list does not hold.
     */
    SUGGEST,
    /**
     * A file field. The user attaches one file. The menu state holds the file as the JSON text
     * of {@code AttachmentInput.Attachment}, never the bytes.
     */
    ATTACHMENT,
    /**
     * A paged picker that runs before the modal, for a list that grows past 25 options, such
     * as the items of an actor.
     */
    PICK,
    /**
     * A paged picker that runs before the modal and collects more than one pick. A
     * {@link #MULTI} field whose feed holds more than 25 rows, or no row, becomes this kind.
     */
    PICK_MANY;

    /** True when a modal collects this kind. A picker field runs before the modal. */
    public boolean inModal() {
        return this != PICK && this != PICK_MANY;
    }

    /** True when the value is a JSON array of picks, which needs one pick at least. */
    public boolean takesList() {
        return this == MULTI || this == PICK_MANY;
    }

    /**
     * The component that fits a parameter source.
     *
     * @param source a source that the reader fills in a form: text, number, choice, yes or no,
     *               many values, a suggestion or a file
     * @throws IllegalArgumentException when the source needs no form field
     */
    public static FieldKind of(ParamSource source) {
        return switch (source) {
            case TEXT -> TEXT;
            case NUMBER -> NUMBER;
            case CHOICE -> CHOICE;
            case BOOL -> BOOL;
            case MULTI -> MULTI;
            case SUGGEST -> SUGGEST;
            case ATTACHMENT -> ATTACHMENT;
            default -> throw new IllegalArgumentException(source.jsonName() + " needs no form field");
        };
    }

    /**
     * The component that fits a declared JSON type, for a parameter the overlay
     * does not list. This is the fallback form that keeps an unlisted parameter
     * reachable instead of losing it.
     */
    public static FieldKind of(ParamType type) {
        return switch (type) {
            case BOOLEAN -> BOOL;
            case INTEGER, NUMBER -> NUMBER;
            default -> TEXT;
        };
    }
}
