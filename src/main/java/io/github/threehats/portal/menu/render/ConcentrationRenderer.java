package io.github.threehats.portal.menu.render;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.format.EmbedFactory;
import net.dv8tion.jda.api.EmbedBuilder;

/**
 * The concentration state of a dnd5e actor.
 *
 * <p>The answer comes from {@code GET /dnd5e/concentration}. It holds {@code actorUuid},
 * {@code isConcentrating}, {@code spell} and {@code effect}. It holds no damage, thus the
 * card gives the rule of the save DC. The answer holds no actor name, thus the caller gives
 * it as the subject.
 */
public final class ConcentrationRenderer {

    /** The rule of the concentration save DC. */
    static final String SAVE_DC = "10, or half the damage if that is higher";

    private ConcentrationRenderer() {}

    /** Renders one answer. The subject is the name of the actor, or null. */
    public static RenderResult render(JsonNode node, String title, String subject) {
        JsonNode body = node != null && node.path("data").isObject() ? node.path("data") : node;
        String heading = title == null || title.isBlank() ? "Concentration" : title;
        if (body == null || !body.path("isConcentrating").isBoolean()) {
            return StatusRenderer.render(node, heading);
        }

        EmbedBuilder eb = new EmbedBuilder().setColor(EmbedFactory.COLOR_NORMAL);
        EmbedLimits.title(eb, heading);
        if (subject != null && !subject.isBlank()) {
            EmbedLimits.addField(eb, "Actor", subject, true);
        }
        if (!body.path("isConcentrating").asBoolean()) {
            EmbedLimits.description(eb, "Not concentrating.");
            return RenderResult.of(EmbedLimits.seal(eb));
        }

        String spell = text(body.path("spell"));
        if (spell == null) {
            spell = text(body.path("effect").path("name"));
        }
        EmbedLimits.description(eb, spell == null ? "**Concentrating**" : "**Concentrating** on " + spell);
        EmbedLimits.addField(eb, "Spell", spell, true);
        EmbedLimits.addField(eb, "Save DC", SAVE_DC, true);
        return RenderResult.of(EmbedLimits.seal(eb));
    }

    private static String text(JsonNode value) {
        return value.isTextual() && !value.asText().isBlank() ? value.asText() : null;
    }
}
