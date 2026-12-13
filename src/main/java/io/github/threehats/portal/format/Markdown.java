package io.github.threehats.portal.format;

/**
 * Discord markdown for a text that comes from Foundry.
 *
 * <p>A player gives a token, an actor and a user their names. Without an escape, a name such
 * as {@code Goblin**} changes the layout of a card, and a name with a line break makes a line
 * that the bot did not write.
 */
public final class Markdown {

    private Markdown() {}

    /**
     * Makes a name safe for a place where Discord reads markdown: an embed description, a
     * field value or a message.
     *
     * <p>The method puts a backslash before each character that starts markdown, and it
     * changes a line break into a space. Do not use it for a place where Discord shows the
     * text as it is, such as a footer, an author line or the label of a select option: the
     * backslash is visible there.
     *
     * @return the safe text, or an empty string for null
     */
    public static String escape(String text) {
        if (text == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(text.length() + 8);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '\\', '*', '_', '~', '`', '|', '>', '[', ']' -> out.append('\\').append(c);
                // A heading and a list start only at the start of a line.
                case '#', '-' -> out.append(out.isEmpty() ? "\\" : "").append(c);
                case '\r' -> { }
                case '\n' -> out.append(' ');
                default -> out.append(c);
            }
        }
        return out.toString();
    }

    /**
     * Like {@link #escape(String)}, with a result of {@code max} characters at most.
     *
     * <p>The cut comes after the escape, because the escape makes the text longer. The cut
     * never divides a backslash from its character: a backslash at the end would escape the
     * marker that the caller puts after the name.
     */
    public static String escape(String text, int max) {
        String safe = escape(text);
        if (safe.length() <= max) {
            return safe;
        }
        int end = Math.max(0, max - 1);
        if (end > 0 && Character.isHighSurrogate(safe.charAt(end - 1))) {
            end--;
        }
        int slashes = 0;
        while (slashes < end && safe.charAt(end - 1 - slashes) == '\\') {
            slashes++;
        }
        if (slashes % 2 == 1) {
            end--;
        }
        return safe.substring(0, end) + "…";
    }
}
