package io.github.threehats.portal.menu.render;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.format.EmbedFactory;
import net.dv8tion.jda.api.EmbedBuilder;

/**
 * The world, its game system and its Foundry version.
 *
 * <p>This is the answer of {@code GET /world-info}, without the relay envelope. It also
 * lists the users and the modules.
 *
 * <pre>{@code
 * { "world": { "title": "Test World" }, "system": { "title": "D&D 5e", "version": "4.3.8" },
 *   "foundryVersion": "12.343", "activeScene": { "name": "Tavern" }, "paused": false }
 * }</pre>
 */
public final class WorldInfoRenderer {

    private WorldInfoRenderer() {}

    /**
     * Renders one answer.
     *
     * @param node  the answer, without the relay envelope
     * @param title the heading when the answer names no world, or null
     */
    public static RenderResult render(JsonNode node, String title) {
        JsonNode world = node == null ? null : node.path("world");
        JsonNode system = node == null ? null : node.path("system");

        String name = text(world, "title", "id");
        if (name == null) {
            name = title == null || title.isBlank() ? "Unknown world" : title;
        }

        EmbedBuilder eb = new EmbedBuilder().setColor(EmbedFactory.COLOR_NORMAL);
        EmbedLimits.title(eb, name);
        EmbedLimits.addField(eb, "Game system", systemLine(system), true);
        EmbedLimits.addField(eb, "Foundry version",
            orDash(text(node, "foundryVersion")), true);

        JsonNode scene = node == null ? null : node.path("activeScene");
        EmbedLimits.addField(eb, "Active scene", text(scene, "name"), true);

        int online = active(node, "users");
        if (online > 0) {
            EmbedLimits.addField(eb, "Connected players", String.valueOf(online), true);
        }
        int modules = active(node, "modules");
        if (modules > 0) {
            EmbedLimits.addField(eb, "Active modules", String.valueOf(modules), true);
        }
        if (node != null && node.path("paused").isBoolean()) {
            EmbedLimits.addField(eb, "Paused", node.path("paused").asBoolean() ? "Yes" : "No", true);
        }
        return RenderResult.of(EmbedLimits.seal(eb));
    }

    /** The system title with its version, such as {@code dnd5e 4.3.8}. */
    private static String systemLine(JsonNode system) {
        String name = text(system, "title", "id");
        if (name == null) {
            return "?";
        }
        String version = text(system, "version");
        return version == null ? name : name + " " + version;
    }

    /** How many entries of one list carry {@code "active": true}, such as the users online. */
    private static int active(JsonNode node, String list) {
        if (node == null) {
            return 0;
        }
        int count = 0;
        for (JsonNode entry : node.path(list)) {
            if (entry.path("active").asBoolean(false)) {
                count++;
            }
        }
        return count;
    }

    private static String orDash(String value) {
        return value == null ? "?" : value;
    }

    private static String text(JsonNode node, String... fields) {
        if (node == null) {
            return null;
        }
        for (String field : fields) {
            JsonNode value = node.get(field);
            if (value != null && value.isValueNode() && !value.isNull() && !value.asText().isBlank()) {
                return value.asText();
            }
        }
        return null;
    }
}
