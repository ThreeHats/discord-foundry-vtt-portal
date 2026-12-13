package io.github.threehats.portal.format;

import com.fasterxml.jackson.databind.JsonNode;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.entities.MessageEmbed;

import java.awt.*;

/**
 * Factory for the Discord MessageEmbed objects that all command responses use.
 */
public final class EmbedFactory {

    private EmbedFactory() {}

    public static final Color COLOR_NORMAL  = new Color(0x5865F2);
    public static final Color COLOR_SUCCESS = new Color(0x57F287);
    public static final Color COLOR_WARN    = new Color(0xFEE75C);
    public static final Color COLOR_DANGER  = new Color(0xED4245);
    public static final Color COLOR_CRIT    = new Color(0xFFD700);
    public static final Color COLOR_FUMBLE  = new Color(0x8B0000);

    /** A red embed. The title names the problem, and the description gives the next step. */
    public static MessageEmbed error(String title, String description) {
        return new EmbedBuilder()
            .setColor(COLOR_DANGER)
            .setTitle(title(title, "Error"))
            .setDescription(cut(description, MessageEmbed.DESCRIPTION_MAX_LENGTH))
            .build();
    }

    /**
     * A title that Discord accepts: at most 256 characters, and never blank.
     *
     * <p>A title can hold a name from Foundry, and JDA throws for a long title and for a
     * blank one.
     *
     * @param fallback the title for a null or blank text. It can be null, which gives an
     *                 embed with no title
     */
    public static String title(String text, String fallback) {
        return text == null || text.isBlank() ? fallback : cut(text.strip(), MessageEmbed.TITLE_MAX_LENGTH);
    }

    /** Cuts text to a length and marks the cut. Null stays null. */
    public static String cut(String text, int max) {
        return text == null || text.length() <= max ? text : text.substring(0, max - 1) + "…";
    }

    /** The answer to a linked member whose Foundry user has no character. */
    public static MessageEmbed noCharacter(String foundryUserName) {
        return error("No character", Texts.noCharacter(foundryUserName));
    }

    public static MessageEmbed success(String title, String description) {
        return new EmbedBuilder()
            .setColor(COLOR_SUCCESS)
            .setTitle(title(title, "Done"))
            .setDescription(cut(description, MessageEmbed.DESCRIPTION_MAX_LENGTH))
            .build();
    }

    public static EmbedBuilder base(String title, Color color) {
        return new EmbedBuilder().setTitle(title(title, null)).setColor(color);
    }

    /** Adds a field and cuts the value to the Discord limit of 1024 characters. */
    public static void addField(EmbedBuilder eb, String name, String value, boolean inline) {
        if (value == null || value.isBlank()) return;
        String safe = value.length() > 1024 ? value.substring(0, 1021) + "…" : value;
        eb.addField(name, safe, inline);
    }

    /** Safe node text reader. Returns the fallback if the node is null or missing. */
    public static String text(JsonNode node, String field, String fallback) {
        if (node == null || !node.has(field) || node.get(field).isNull()) return fallback;
        return node.get(field).asText(fallback);
    }

    public static int asInt(JsonNode node, String field, int fallback) {
        if (node == null || !node.has(field) || node.get(field).isNull()) return fallback;
        return node.get(field).asInt(fallback);
    }

    /** Draws an HP bar with Unicode blocks. */
    public static String hpBar(int current, int max) {
        if (max <= 0) return "";
        int bars = 10;
        int filled = (int) Math.round((double) current / max * bars);
        filled = Math.max(0, Math.min(bars, filled));
        return Glyphs.METER_FULL.repeat(filled) + Glyphs.METER_EMPTY.repeat(bars - filled)
            + " " + current + "/" + max;
    }

    /** Formats a modifier with its sign (for example +3 and -1). */
    public static String signed(int value) {
        return value >= 0 ? "+" + value : String.valueOf(value);
    }

    /**
     * Sets the thumbnail on an embed if stats.img is a public http/https URL.
     *
     * <p>An image path in Foundry can hold a space, and Discord refuses such a URL. The
     * card then has no thumbnail.
     */
    public static void setPortrait(EmbedBuilder eb, JsonNode stats) {
        String img = imageUrl(text(stats, "img", null));
        if (img != null) {
            eb.setThumbnail(img);
        }
    }

    /** The URL, or null when it is not an http or https URL that an embed accepts. */
    public static String imageUrl(String url) {
        if (url == null || !(url.startsWith("http://") || url.startsWith("https://"))) {
            return null;
        }
        return url.length() <= MessageEmbed.URL_MAX_LENGTH && EmbedBuilder.URL_PATTERN.matcher(url).matches()
            ? url : null;
    }
}
