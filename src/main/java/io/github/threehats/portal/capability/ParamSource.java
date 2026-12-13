package io.github.threehats.portal.capability;

/**
 * Where the value of one capability parameter comes from.
 *
 * <p>The overlay gives one source to each parameter it lists. The source tells
 * the engine whether the bot fills the value, the user types it, or a picker
 * step collects it. See {@code docs/OVERLAY-SCHEMA.md}.
 */
public enum ParamSource {

    /** The active character uuid of the invoking user. */
    ACTIVE_ACTOR("activeActor"),
    /** The Foundry user id of the invoking user. */
    USER("user"),
    /** A modal text input. */
    TEXT("text"),
    /** A modal text input that must hold a number. */
    NUMBER("number"),
    /** A modal select menu. Needs a {@code choices} list. */
    CHOICE("choice"),
    /** A modal Yes and No select menu. */
    BOOL("bool"),
    /**
     * A modal select menu that takes more than one value. Needs a {@code source} feed.
     * The relay gets the picked values as a JSON array.
     */
    MULTI("multi"),
    /** A picker step that runs before the form. Needs a {@code source} feed. */
    PICK("pick"),
    /** A fixed value from the overlay. Needs a {@code value}. */
    CONST("const"),
    /**
     * A JSON object of numbers. Needs a {@code keys} list. The form shows one number field
     * for each key, and the relay gets the keys that the user filled in.
     */
    OBJECT("object"),
    /**
     * A JSON array of texts. Needs a {@code count}. The form shows that number of text
     * fields, and the relay gets the texts that the user filled in, in form order.
     */
    LIST("list"),
    /**
     * A modal select of suggested values, with an "Other" choice and a text input. Needs a
     * {@code choices} list. The relay gets the chosen suggestion or the typed text.
     */
    SUGGEST("suggest"),
    /**
     * A modal file field. The bot downloads the file from Discord and uploads it to Foundry
     * itself. See {@code interaction.AttachmentInput}.
     */
    ATTACHMENT("attachment"),
    /**
     * A modal text input for a Foundry path or a URL, and a file field beside it. The user gives
     * one of the two. The bot uploads a file to the world folder and sends its Foundry path.
     */
    IMAGE("image");

    private final String jsonName;

    ParamSource(String jsonName) {
        this.jsonName = jsonName;
    }

    /** The spelling the overlay file uses. */
    public String jsonName() {
        return jsonName;
    }

    /**
     * Maps an overlay {@code from} value onto this enum.
     *
     * @param value the raw text from the overlay file
     * @return the matching source
     * @throws IllegalArgumentException when the text names no source
     */
    public static ParamSource fromJson(String value) {
        if (value != null) {
            String text = value.trim();
            for (ParamSource source : values()) {
                if (source.jsonName.equals(text)) {
                    return source;
                }
            }
        }
        throw new IllegalArgumentException("\"" + value + "\" is not a parameter source. Use one of: "
                + "activeActor, user, text, number, choice, bool, multi, pick, const, object, list, suggest, attachment, image");
    }
}
