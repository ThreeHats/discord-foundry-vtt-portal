package io.github.threehats.portal.menu.render;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.format.EmbedFactory;
import net.dv8tion.jda.api.EmbedBuilder;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * A distance on the canvas.
 *
 * <p>{@code GET /measure-distance} answers with the distance in the units of the scene grid.
 * The relay envelope keeps one more {@code data} level, which this card reads too:
 *
 * <pre>{@code
 * { "type": "measure-distance-result",
 *   "data": { "distance": 35.355, "units": "ft", "origin": { "x": 0, "y": 0 },
 *             "target": { "x": 500, "y": 500 }, "sceneId": "..." } }
 * }</pre>
 */
public final class DistanceRenderer {

    /** The decimal places that the card shows. */
    public static final int DECIMALS = 1;

    private DistanceRenderer() {}

    /**
     * Renders one answer.
     *
     * @param node    the answer, without the relay envelope
     * @param title the heading of the card, or null
     */
    public static RenderResult render(JsonNode node, String title) {
        JsonNode body = node != null && node.path("data").isObject() ? node.path("data") : node;
        JsonNode distance = body == null ? null : body.get("distance");
        String heading = title == null || title.isBlank() ? "Distance" : title;
        if (distance == null || !distance.isNumber() || !Double.isFinite(distance.asDouble())) {
            return StatusRenderer.render(node, heading);
        }

        String units = body.path("units").asText("").trim();
        EmbedBuilder eb = new EmbedBuilder().setColor(EmbedFactory.COLOR_NORMAL);
        EmbedLimits.title(eb, heading);
        EmbedLimits.description(eb, "**" + number(distance.asDouble()) + (units.isEmpty() ? "" : " " + units) + "**");
        EmbedLimits.addField(eb, "From", point(body.path("origin")), true);
        EmbedLimits.addField(eb, "To", point(body.path("target")), true);
        return RenderResult.of(EmbedLimits.seal(eb));
    }

    /** A number with at most {@value #DECIMALS} decimal place and no trailing zero. */
    static String number(double value) {
        return BigDecimal.valueOf(value).setScale(DECIMALS, RoundingMode.HALF_UP)
            .stripTrailingZeros().toPlainString();
    }

    private static String point(JsonNode point) {
        if (!point.path("x").isNumber() || !point.path("y").isNumber()
                || !Double.isFinite(point.path("x").asDouble()) || !Double.isFinite(point.path("y").asDouble())) {
            return null;
        }
        return "x " + number(point.path("x").asDouble()) + ", y " + number(point.path("y").asDouble());
    }
}
