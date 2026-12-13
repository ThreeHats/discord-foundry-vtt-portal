package io.github.threehats.portal.menu.render;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.format.EmbedFactory;
import net.dv8tion.jda.api.EmbedBuilder;

/**
 * The current time of the world.
 *
 * <p>{@code GET /time} answers with the reading of the calendar module that the world uses:
 *
 * <pre>{@code
 * { "source": "simple-calendar", "worldTime": 86400, "display": "January 02, 1970 00:00:00",
 *   "components": { "weekdayName": "Friday", "seasonName": "Winter", ... },
 *   "moons": [ { "name": "Moon", "phase": "Waning Crescent" } ] }
 * }</pre>
 *
 * <p>A world with no calendar module answers with {@code "source": "world-time"} and no
 * {@code display}. The card then shows the world time in days, hours, minutes and seconds.
 */
public final class TimeRenderer {

    /** The {@code source} value of a world with no calendar module. */
    public static final String NO_CALENDAR = "world-time";

    /** The most moons that one card names. */
    public static final int MAX_MOONS = 5;

    private TimeRenderer() {}

    /**
     * Renders one answer.
     *
     * @param node  the answer, without the relay envelope
     * @param title the heading of the card, or null
     */
    public static RenderResult render(JsonNode node, String title) {
        EmbedBuilder eb = new EmbedBuilder().setColor(EmbedFactory.COLOR_NORMAL);
        EmbedLimits.title(eb, title == null || title.isBlank() ? "World time" : title);

        String display = text(node, "display");
        JsonNode seconds = node == null ? null : node.get("worldTime");
        String elapsed = seconds != null && seconds.isNumber() ? elapsed(seconds.asLong()) : null;
        if (display != null) {
            EmbedLimits.description(eb, "**" + display + "**");
        } else if (elapsed != null) {
            EmbedLimits.description(eb, "**" + elapsed + "**");
        } else {
            EmbedLimits.description(eb, "The answer holds no time.");
        }

        JsonNode components = node == null ? null : node.path("components");
        EmbedLimits.addField(eb, "Weekday", text(components, "weekdayName"), true);
        EmbedLimits.addField(eb, "Season", text(components, "seasonName"), true);
        EmbedLimits.addField(eb, "Moons", moons(node), false);
        if (display != null && elapsed != null) {
            EmbedLimits.addField(eb, "World time", elapsed, true);
        }

        String source = text(node, "source");
        if (source != null) {
            EmbedLimits.footer(eb, NO_CALENDAR.equals(source) ? "No calendar module" : "Calendar: " + source);
        }
        return RenderResult.of(EmbedLimits.seal(eb));
    }

    /** A count of seconds as days, hours, minutes and seconds, such as {@code 1d 02:03:04}. */
    static String elapsed(long total) {
        long sign = total < 0 ? -1 : 1;
        long abs = Math.abs(total);
        long days = abs / 86_400;
        long rest = abs % 86_400;
        String clock = String.format("%02d:%02d:%02d", rest / 3600, (rest % 3600) / 60, rest % 60);
        String text = days > 0 ? days + "d " + clock : clock;
        return sign < 0 ? "-" + text : text;
    }

    private static String moons(JsonNode node) {
        if (node == null || !node.path("moons").isArray()) {
            return null;
        }
        StringBuilder out = new StringBuilder();
        int shown = 0;
        for (JsonNode moon : node.path("moons")) {
            if (shown == MAX_MOONS) {
                break;
            }
            String name = text(moon, "name");
            String phase = text(moon, "phase");
            if (name == null && phase == null) {
                continue;
            }
            out.append(name == null ? "Moon" : name).append(phase == null ? "" : ": " + phase).append('\n');
            shown++;
        }
        return out.toString().stripTrailing();
    }

    private static String text(JsonNode node, String field) {
        if (node == null) {
            return null;
        }
        JsonNode value = node.get(field);
        if (value == null || !value.isValueNode() || value.isNull() || value.asText().isBlank()) {
            return null;
        }
        return value.asText();
    }
}
