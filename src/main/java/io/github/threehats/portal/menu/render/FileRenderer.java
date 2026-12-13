package io.github.threehats.portal.menu.render;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.format.EmbedFactory;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.utils.FileUpload;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.zip.GZIPOutputStream;

/**
 * A chat export as an attached file.
 *
 * <p>An export holds the whole chat log, and a session log is far longer than a message.
 * The card therefore attaches the log as a file and names the count of messages. A file
 * over the upload limit of the guild goes out gzipped. When the gzipped file is also too
 * large, the card asks for a shorter time range.
 */
public final class FileRenderer {

    private FileRenderer() {}

    /** The name part that stands for the world when the answer names none. */
    public static final String DEFAULT_WORLD = "world";

    /**
     * Renders an export answer as an attachment.
     *
     * @param node        the answer of the relay
     * @param title       the heading of the card
     * @param uploadLimit the largest file that the guild accepts, in bytes. 0 or less means
     *                    the Discord default
     */
    public static RenderResult render(JsonNode node, String title, long uploadLimit) {
        String heading = title == null ? "Chat export" : title;
        JsonNode export = export(node);
        if (export == null) {
            return StatusRenderer.render(node, heading);
        }
        boolean text = "text".equalsIgnoreCase(export.path("format").asText("json"));
        byte[] bytes = (text ? export.path("content").asText("") : export.toPrettyString())
            .getBytes(StandardCharsets.UTF_8);
        String name = filename(export, text ? "txt" : "json");
        long limit = uploadLimit > 0 ? uploadLimit : Message.MAX_FILE_SIZE;
        if (bytes.length > limit) {
            bytes = gzip(bytes);
            name = name + ".gz";
        }
        if (bytes.length > limit) {
            return StatusRenderer.failed(heading, "The export is " + (bytes.length / 1024)
                + " kB after compression. This server accepts " + (limit / 1024)
                + " kB. Set From and To to export a shorter time range.");
        }
        int count = export.path("count").asInt(0);
        EmbedBuilder eb = EmbedFactory.base(EmbedLimits.trim(heading, EmbedLimits.MAX_TITLE),
            EmbedFactory.COLOR_NORMAL);
        EmbedLimits.description(eb, count + (count == 1 ? " message" : " messages")
            + " in `" + name + "`.");
        return RenderResult.withFile(EmbedLimits.seal(eb), FileUpload.fromData(bytes, name));
    }

    /** The export object of the answer, or null when the answer holds none. */
    private static JsonNode export(JsonNode node) {
        if (node == null) {
            return null;
        }
        for (JsonNode candidate : new JsonNode[] {node, node.path("data")}) {
            if (candidate.isObject() && candidate.has("format")) {
                return candidate;
            }
        }
        return null;
    }

    /** The attachment name, {@code chat-export-<world>-<date>.<extension>}. */
    static String filename(JsonNode export, String extension) {
        String world = export.path("worldTitle").asText("")
            .toLowerCase(Locale.ROOT)
            .replaceAll("[^a-z0-9]+", "-")
            .replaceAll("^-+|-+$", "");
        if (world.isEmpty()) {
            world = DEFAULT_WORLD;
        }
        long at = export.path("exportedAt").asLong(0);
        LocalDate date = at > 0
            ? Instant.ofEpochMilli(at).atZone(ZoneOffset.UTC).toLocalDate()
            : LocalDate.now(ZoneOffset.UTC);
        return "chat-export-" + world + "-" + date + "." + extension;
    }

    private static byte[] gzip(byte[] bytes) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(bytes.length / 4 + 64);
        try (GZIPOutputStream zip = new GZIPOutputStream(out)) {
            zip.write(bytes);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }
}
