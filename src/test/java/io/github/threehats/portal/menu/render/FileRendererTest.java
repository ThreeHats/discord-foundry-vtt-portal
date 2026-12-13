package io.github.threehats.portal.menu.render;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.threehats.portal.capability.RenderKind;
import io.github.threehats.portal.format.EmbedFactory;
import net.dv8tion.jda.api.utils.FileUpload;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Random;
import java.util.zip.GZIPInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Proves that a chat export arrives as one attachment and never as a cut message. */
class FileRendererTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** 2023-11-14, in epoch ms. */
    private static final long EXPORTED_AT = 1_700_000_000_000L;

    private static ObjectNode textExport(String content) {
        ObjectNode data = MAPPER.createObjectNode();
        data.put("format", "text");
        data.put("count", 3);
        data.put("worldTitle", "Lost Mine of Phandelver");
        data.put("exportedAt", EXPORTED_AT);
        data.put("content", content);
        ObjectNode answer = MAPPER.createObjectNode();
        answer.put("success", true);
        answer.set("data", data);
        return answer;
    }

    private static RenderResult render(ObjectNode answer, long limit) {
        return Renderers.render(RenderKind.FILE,
            RenderInput.of(answer).withTitle("Export the chat log").withUploadLimit(limit));
    }

    private static byte[] bytes(FileUpload file) throws Exception {
        try (InputStream in = file.getData()) {
            return in.readAllBytes();
        }
    }

    @Test
    @DisplayName("a 200 kB text export becomes one whole attachment")
    void largeTextIsOneFile() throws Exception {
        String content = "[12:00] Vex: hello\n".repeat(200 * 1024 / 19 + 1);
        RenderResult result = render(textExport(content), 10L * 1024 * 1024);

        assertEquals(1, result.files().size());
        FileUpload file = result.files().get(0);
        assertEquals("chat-export-lost-mine-of-phandelver-2023-11-14.txt", file.getName());
        assertEquals(content, new String(bytes(file), StandardCharsets.UTF_8));
        assertEquals(1, result.embeds().size());
        assertTrue(result.embeds().get(0).getDescription().startsWith("3 messages"));
    }

    @Test
    @DisplayName("a json export keeps the whole answer in a .json file")
    void jsonExport() throws Exception {
        ObjectNode data = MAPPER.createObjectNode();
        data.put("format", "json");
        data.put("count", 1);
        data.putNull("worldTitle");
        data.put("exportedAt", EXPORTED_AT);
        ArrayNode messages = data.putArray("messages");
        messages.addObject().put("content", "hello");
        RenderResult result = render(data, 0);

        FileUpload file = result.files().get(0);
        assertEquals("chat-export-world-2023-11-14.json", file.getName());
        assertEquals(data, MAPPER.readTree(bytes(file)));
    }

    @Test
    @DisplayName("an export over the upload limit goes out gzipped")
    void overLimitIsGzipped() throws Exception {
        String content = "[12:00] Vex: hello\n".repeat(20_000);
        RenderResult result = render(textExport(content), 64 * 1024);

        assertEquals(1, result.files().size());
        FileUpload file = result.files().get(0);
        assertTrue(file.getName().endsWith(".txt.gz"));
        byte[] zipped = bytes(file);
        assertTrue(zipped.length <= 64 * 1024);
        try (InputStream in = new GZIPInputStream(new java.io.ByteArrayInputStream(zipped))) {
            assertEquals(content, new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    @Test
    @DisplayName("an export that stays too large after gzip asks for a shorter time range")
    void tooLargeAsksForRange() {
        byte[] noise = new byte[200 * 1024];
        new Random(1).nextBytes(noise);
        String content = java.util.Base64.getEncoder().encodeToString(noise);
        RenderResult result = render(textExport(content), 64 * 1024);

        assertTrue(result.files().isEmpty());
        assertEquals(EmbedFactory.COLOR_DANGER, result.embeds().get(0).getColor());
        assertTrue(result.embeds().get(0).getDescription().contains("From and To"));
    }

    @Test
    @DisplayName("a refused export gives the failure card and no file")
    void refusal() {
        ObjectNode answer = MAPPER.createObjectNode();
        answer.put("success", false);
        answer.put("error", "Invalid format");
        RenderResult result = render(answer, 0);

        assertTrue(result.files().isEmpty());
        assertEquals(EmbedFactory.COLOR_DANGER, result.embeds().get(0).getColor());
    }
}
