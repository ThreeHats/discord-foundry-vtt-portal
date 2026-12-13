package io.github.threehats.portal.menu.render;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * What a renderer needs besides the answer itself.
 *
 * <p>A capability answers with JSON, or with bytes for the four binary operations. The
 * record carries both shapes, and {@link Renderers} picks the one that the renderer reads.
 *
 * @param json     the JSON answer, or null for a binary answer
 * @param bytes    the binary answer, or null for a JSON answer
 * @param filename the attachment name of a binary answer, or null
 * @param title    the heading of the card, or null
 * @param subject  the actor or the user that the card names, or null
 * @param page     the page of a list answer, counted from 0
 * @param token       a state token for the page buttons, or null
 * @param uploadLimit the largest attachment that the guild accepts, in bytes, or 0 for the
 *                    Discord default
 * @param gm          true when the reader has a verified link to a Foundry GM user. A card
 *                    then keeps the text that Foundry shows only to a GM
 */
public record RenderInput(JsonNode json, byte[] bytes, String filename, String title,
                          String subject, int page, String token, long uploadLimit, boolean gm) {

    /** A JSON answer with no heading. */
    public static RenderInput of(JsonNode json) {
        return new RenderInput(json, null, null, null, null, 0, null, 0, false);
    }

    /** A binary answer. */
    public static RenderInput binary(byte[] bytes, String filename) {
        return new RenderInput(null, bytes, filename, null, null, 0, null, 0, false);
    }

    /** A copy with a heading. */
    public RenderInput withTitle(String title) {
        return new RenderInput(json, bytes, filename, title, subject, page, token, uploadLimit, gm);
    }

    /** A copy that names the actor or the user. */
    public RenderInput withSubject(String subject) {
        return new RenderInput(json, bytes, filename, title, subject, page, token, uploadLimit, gm);
    }

    /** A copy on another page. */
    public RenderInput withPage(int page) {
        return new RenderInput(json, bytes, filename, title, subject, page, token, uploadLimit, gm);
    }

    /** A copy that carries a state token for the page buttons. */
    public RenderInput withToken(String token) {
        return new RenderInput(json, bytes, filename, title, subject, page, token, uploadLimit, gm);
    }

    /** A copy that carries the upload limit of the guild. */
    public RenderInput withUploadLimit(long uploadLimit) {
        return new RenderInput(json, bytes, filename, title, subject, page, token, uploadLimit, gm);
    }

    /** A copy for a reader who is, or is not, a Foundry GM. */
    public RenderInput withGm(boolean gm) {
        return new RenderInput(json, bytes, filename, title, subject, page, token, uploadLimit, gm);
    }
}
