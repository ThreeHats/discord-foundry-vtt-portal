package io.github.threehats.portal.capability;

import java.util.Locale;

/**
 * Which renderer formats the response of a capability.
 *
 * <p>The overlay names the renderer, because the OpenAPI document describes the
 * shape of a response but not how a reader should see it.
 */
public enum RenderKind {

    /** A dice result. */
    ROLL,
    /** One document as a card. */
    ENTITY,
    /** A paged list. */
    LIST,
    /** A short confirmation line. */
    STATUS,
    /** An attached image, for the binary endpoints. */
    IMAGE,
    /** The status of a roll request, one line per actor. */
    ROLL_REQUEST,
    /** The answers to a player prompt, one line per user. */
    PROMPT,
    /** A text or JSON file as an attachment, for an answer that no message holds. */
    FILE,
    /** The world, its game system and its Foundry version. */
    WORLD_INFO,
    /** The current time of the world. */
    TIME,
    /** A distance on the canvas. */
    DISTANCE,
    /** The concentration of a dnd5e actor. */
    CONCENTRATION,
    /** A fallback summary of the raw JSON. */
    RAW;

    /** The renderer of an entry that names none. */
    public static final RenderKind DEFAULT = RAW;

    /** The spelling the overlay file uses, which is the lower-case name. */
    public String jsonName() {
        return name().toLowerCase(Locale.ROOT);
    }

    /**
     * Maps an overlay {@code render} value onto this enum.
     *
     * @param value the raw text, or null for the default
     * @return the matching renderer, or {@link #DEFAULT} when the text is absent
     * @throws IllegalArgumentException when the text names no renderer
     */
    public static RenderKind fromJson(String value) {
        if (value == null || value.isBlank()) {
            return DEFAULT;
        }
        String text = value.trim().toLowerCase(Locale.ROOT);
        for (RenderKind kind : values()) {
            if (kind.jsonName().equals(text)) {
                return kind;
            }
        }
        throw new IllegalArgumentException(
                "\"" + value + "\" is not a renderer. Use roll, entity, list, status, image, roll_request, prompt, file, world_info, time, distance, concentration or raw");
    }
}
