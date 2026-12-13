package io.github.threehats.portal.menu.render;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.MissingNode;
import io.github.threehats.portal.format.CharacterSheetBuilder;
import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.format.FoundryHtml;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.entities.MessageEmbed;

import java.util.Map;

/**
 * One document as a card.
 *
 * <p>An actor detail answer goes to {@link CharacterSheetBuilder}, which draws the full
 * sheet with the meters and the glyphs. Every other document gets a generic card of its
 * name, its type and its plain fields.
 */
public final class EntityRenderer {

    private EntityRenderer() {}

    /** The number of plain fields that the generic card shows. */
    public static final int MAX_GENERIC_FIELDS = 12;

    /**
     * Renders a document answer.
     *
     * @param gm true when the reader is a Foundry GM, who also reads the secret blocks of a
     *           journal page
     */
    public static RenderResult render(JsonNode node, String title, boolean gm) {
        JsonNode data = unwrap(node);
        if (isActorSheet(data)) {
            return RenderResult.of(CharacterSheetBuilder.embed(data));
        }
        JsonNode page = data == null ? null : data.get("page");
        if (page != null && page.isObject()) {
            return RenderResult.of(journalPage(page, gm));
        }
        return RenderResult.of(card(data == null ? MissingNode.getInstance() : data, title));
    }

    /** A journal page: its name and its text, or its image. */
    private static MessageEmbed journalPage(JsonNode page, boolean gm) {
        EmbedBuilder eb = EmbedFactory.base(
            EmbedLimits.trim(name(page, "Journal page"), EmbedLimits.MAX_TITLE),
            EmbedFactory.COLOR_NORMAL);
        String content = EmbedFactory.text(page, "content", "");
        String body = content.isBlank() ? "" : FoundryHtml.toDescription(content, gm);
        String src = EmbedFactory.text(page, "src", null);
        String image = EmbedFactory.imageUrl(src);
        if (image != null) eb.setImage(image);
        String caption = EmbedFactory.text(page, "caption", null);
        if (body.isBlank()) body = caption != null ? caption : (src != null ? "`" + src + "`" : "The page has no text.");
        EmbedLimits.description(eb, body);
        return EmbedLimits.seal(eb);
    }

    /** True when the node carries the shape that the character sheet builder reads. */
    public static boolean isActorSheet(JsonNode node) {
        return node != null && node.isObject()
            && node.path("stats").isObject() && node.path("abilities").isObject();
    }

    private static MessageEmbed card(JsonNode data, String title) {
        String name = name(data, title == null || title.isBlank() ? "Document" : title);
        EmbedBuilder eb = EmbedFactory.base(EmbedLimits.trim(name, EmbedLimits.MAX_TITLE),
            EmbedFactory.COLOR_NORMAL);
        EmbedFactory.setPortrait(eb, data);

        String type = EmbedFactory.text(data, "type", null);
        String uuid = EmbedFactory.text(data, "uuid", EmbedFactory.text(data, "_id", null));
        StringBuilder head = new StringBuilder();
        if (type != null) {
            head.append("Type: ").append(type).append('\n');
        }
        if (uuid != null) {
            head.append("`").append(uuid).append("`");
        }
        if (head.length() > 0) {
            EmbedLimits.description(eb, head.toString().stripTrailing());
        }

        int placed = 0;
        for (Map.Entry<String, JsonNode> entry : data.properties()) {
            if (placed >= MAX_GENERIC_FIELDS) {
                break;
            }
            if (skip(entry.getKey()) || !entry.getValue().isValueNode()) {
                continue;
            }
            // A text of a document, such as the description of a table, is an HTML field in
            // Foundry and can hold a secret block.
            String value = entry.getValue().isTextual()
                ? FoundryHtml.toField(entry.getValue().asText())
                : entry.getValue().asText();
            if (value.isBlank()) {
                continue;
            }
            if (!EmbedLimits.addField(eb, entry.getKey(), value, true)) {
                break;
            }
            placed++;
        }
        return EmbedLimits.seal(eb);
    }

    /** The name of a document, or the fallback when the document has no name or a blank one. */
    private static String name(JsonNode node, String fallback) {
        String name = EmbedFactory.text(node, "name", null);
        return name == null || name.isBlank() ? fallback : name;
    }

    private static boolean skip(String key) {
        return key.equals("name") || key.equals("type") || key.equals("uuid")
            || key.equals("_id") || key.equals("img") || key.equals("requestId");
    }

    /** Takes the document out of a {@code data} wrapper. */
    public static JsonNode unwrap(JsonNode node) {
        if (node == null) {
            return null;
        }
        JsonNode data = node.get("data");
        return data != null && data.isObject() ? data : node;
    }
}
