package io.github.threehats.portal.capability;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * What the overlay says about one parameter of one capability.
 *
 * <p>The OpenAPI document gives the wire name, the type and the required flag.
 * It gives no choice list and no hint about where a value comes from. This
 * record carries that missing half.
 *
 * @param name     the wire name, which matches a {@link ParamSpec#name()}
 * @param from     where the value comes from
 * @param label    the text the user reads, or null to derive one from the name
 * @param choices  the named choice list, for {@link ParamSource#CHOICE} and
 *                 {@link ParamSource#SUGGEST}. The text {@code {system}} in the name
 *                 stands for the game system id of the world
 * @param source   the named picker feed, for {@link ParamSource#PICK} and
 *                 {@link ParamSource#MULTI}
 * @param value    the fixed value, for {@link ParamSource#CONST}
 * @param optional true when the overlay marks the field as one the user may
 *                 leave blank. The document wins on this: a parameter the relay
 *                 demands stays required whatever the overlay says
 * @param escapeHtml true when Foundry shows the value as HTML, thus the bot
 *                 escapes the text before the call. Only for {@link ParamSource#TEXT}
 * @param keys     the keys of the object, in form order, for {@link ParamSource#OBJECT}.
 *                 Empty for every other source
 * @param count    the number of text fields, for {@link ParamSource#LIST}. Zero for every
 *                 other source
 */
public record ParamOverlay(
        String name,
        ParamSource from,
        String label,
        String choices,
        String source,
        String value,
        boolean optional,
        boolean escapeHtml,
        List<ObjectKey> keys,
        int count) {

    public ParamOverlay {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(from, "from");
        label = blankToNull(label);
        choices = blankToNull(choices);
        source = blankToNull(source);
        keys = keys == null ? List.of() : List.copyOf(keys);
        if (from == ParamSource.OBJECT && keys.isEmpty()) {
            throw new IllegalArgumentException("parameter " + name + " is an object and needs a \"keys\" list");
        }
        if (from != ParamSource.OBJECT && !keys.isEmpty()) {
            throw new IllegalArgumentException("parameter " + name + " sets \"keys\", which applies only to object");
        }
        Set<String> seen = new HashSet<>();
        for (ObjectKey key : keys) {
            if (!seen.add(key.key())) {
                throw new IllegalArgumentException("parameter " + name + " lists the key \"" + key.key() + "\" twice");
            }
        }
        if (from == ParamSource.LIST && count < 1) {
            throw new IllegalArgumentException("parameter " + name + " is a list and needs a \"count\" of 1 or more");
        }
        if (from != ParamSource.LIST && count != 0) {
            throw new IllegalArgumentException("parameter " + name + " sets \"count\", which applies only to list");
        }
        if (from == ParamSource.CONST && value == null) {
            throw new IllegalArgumentException("parameter " + name + " is a const and needs a \"value\"");
        }
        if (from == ParamSource.CHOICE && choices == null) {
            throw new IllegalArgumentException("parameter " + name + " is a choice and needs a \"choices\" list");
        }
        if (from == ParamSource.SUGGEST && choices == null) {
            throw new IllegalArgumentException("parameter " + name + " is a suggest and needs a \"choices\" list");
        }
        if (from == ParamSource.PICK && source == null) {
            throw new IllegalArgumentException("parameter " + name + " is a pick and needs a \"source\" feed");
        }
        if (from == ParamSource.MULTI && source == null) {
            throw new IllegalArgumentException("parameter " + name + " is a multi and needs a \"source\" feed");
        }
        if (escapeHtml && from != ParamSource.TEXT) {
            throw new IllegalArgumentException("parameter " + name + " sets \"escapeHtml\", which applies only to text");
        }
    }

    /** An entry with no list count, for every source but {@link ParamSource#LIST}. */
    public ParamOverlay(String name, ParamSource from, String label, String choices, String source,
                        String value, boolean optional, boolean escapeHtml, List<ObjectKey> keys) {
        this(name, from, label, choices, source, value, optional, escapeHtml, keys, 0);
    }

    /** An entry with no object keys, for every source but {@link ParamSource#OBJECT}. */
    public ParamOverlay(String name, ParamSource from, String label, String choices, String source,
                        String value, boolean optional, boolean escapeHtml) {
        this(name, from, label, choices, source, value, optional, escapeHtml, List.of());
    }

    /**
     * One key of an {@link ParamSource#OBJECT} parameter, which the form collects as a number.
     *
     * @param key   the key in the JSON object
     * @param label the text the user reads, or null to derive one from the key
     * @param min   the smallest value the bot accepts, or null for no limit
     * @param max   the largest value the bot accepts, or null for no limit
     * @param whole true when the bot accepts only a whole number, for example a count of coins
     */
    public record ObjectKey(String key, String label, Double min, Double max, boolean whole) {

        /** A key that also accepts a fraction. */
        public ObjectKey(String key, String label, Double min, Double max) {
            this(key, label, min, max, false);
        }

        public ObjectKey {
            if (key == null || key.isBlank()) {
                throw new IllegalArgumentException("an object key needs a \"key\"");
            }
            key = key.trim();
            if (key.contains(".")) {
                throw new IllegalArgumentException("the object key \"" + key + "\" must not hold a dot");
            }
            label = blankToNull(label);
            if (min != null && max != null && min > max) {
                throw new IllegalArgumentException("the object key \"" + key + "\" has a min above its max");
            }
        }

        /** The text the user reads, derived from the key when the overlay gives none. */
        public String displayLabel() {
            return label != null ? label : ParamLabels.humanize(key);
        }
    }

    /** A plain text field with no extra settings. */
    public static ParamOverlay text(String name) {
        return new ParamOverlay(name, ParamSource.TEXT, null, null, null, null, false, false);
    }

    /** A fixed value the user never sees. */
    public static ParamOverlay constant(String name, String value) {
        return new ParamOverlay(name, ParamSource.CONST, null, null, null, value, false, false);
    }

    /** The text the user reads, derived from the wire name when the overlay gives none. */
    public String displayLabel() {
        return label != null ? label : ParamLabels.humanize(name);
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text;
    }
}
