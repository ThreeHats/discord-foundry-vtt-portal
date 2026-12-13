package io.github.threehats.portal.capability;

import java.util.Locale;
import java.util.Set;

/** Turns a wire parameter name into text a reader understands. */
public final class ParamLabels {

    /** Words that read better in capitals. */
    private static final Set<String> ACRONYMS = Set.of("uuid", "id", "hp", "ac", "url", "js", "npc", "xp", "pc");

    private ParamLabels() {
    }

    /**
     * Builds a display label from a camel case wire name.
     *
     * <p>{@code actorUuid} becomes {@code Actor UUID} and {@code clampToMax}
     * becomes {@code Clamp to max}. An overlay entry can override the result.
     *
     * @param name the wire name
     * @return the label, or an empty string when the name is empty
     */
    public static String humanize(String name) {
        if (name == null || name.isBlank()) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        StringBuilder word = new StringBuilder();
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c == '_' || c == '-' || c == '.' || c == ' ') {
                flush(out, word);
            } else if (Character.isUpperCase(c) && word.length() > 0) {
                flush(out, word);
                word.append(c);
            } else {
                word.append(c);
            }
        }
        flush(out, word);
        if (out.length() > 0) {
            out.setCharAt(0, Character.toUpperCase(out.charAt(0)));
        }
        return out.toString();
    }

    private static void flush(StringBuilder out, StringBuilder word) {
        if (word.length() == 0) {
            return;
        }
        String lower = word.toString().toLowerCase(Locale.ROOT);
        if (out.length() > 0) {
            out.append(' ');
        }
        out.append(ACRONYMS.contains(lower) ? lower.toUpperCase(Locale.ROOT) : lower);
        word.setLength(0);
    }
}
