package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.capability.CapabilityException;
import io.github.threehats.portal.interaction.AttachmentInput;
import io.github.threehats.portal.menu.MenuContext;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SceneFromMapTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static byte[] png(int width, int height) {
        byte[] b = new byte[33];
        byte[] head = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0, 0, 0, 13, 'I', 'H', 'D', 'R'};
        System.arraycopy(head, 0, b, 0, head.length);
        put32(b, 16, width);
        put32(b, 20, height);
        return b;
    }

    private static void put32(byte[] b, int at, int value) {
        b[at] = (byte) (value >>> 24);
        b[at + 1] = (byte) (value >>> 16);
        b[at + 2] = (byte) (value >>> 8);
        b[at + 3] = (byte) value;
    }

    private static SceneFromMap.Upload uploadOf(byte[] image, String path) {
        return inspect -> {
            try {
                Path temp = Files.createTempFile("scene-test-", ".part");
                try {
                    Files.write(temp, image);
                    inspect.accept(temp);
                } finally {
                    Files.deleteIfExists(temp);
                }
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
            return MAPPER.createObjectNode().put("success", true).put("path", path);
        };
    }

    @Test
    void theDataObjectHoldsTheFiveFields() {
        SceneFromMap.Form form = SceneFromMap.Form.parse("Goblin Cave", "140");
        List<Map<String, Object>> sent = new ArrayList<>();

        SceneFromMap.create(form, uploadOf(png(4200, 2800), "discord-uploads/w/cave-x.png"), data -> {
            sent.add(data);
            return MAPPER.createObjectNode().put("name", "Goblin Cave");
        });

        assertEquals(1, sent.size());
        Map<String, Object> data = sent.get(0);
        assertEquals(Set.of("name", "background", "grid", "width", "height"), data.keySet());
        assertEquals("Goblin Cave", data.get("name"));
        assertEquals(Map.of("src", "discord-uploads/w/cave-x.png"), data.get("background"));
        assertEquals(Map.of("size", 140), data.get("grid"));
        assertEquals(4200, data.get("width"));
        assertEquals(2800, data.get("height"));
    }

    @Test
    void aFailedUploadStopsBeforeTheCreate() {
        SceneFromMap.Form form = SceneFromMap.Form.parse("Cave", "");
        List<Map<String, Object>> sent = new ArrayList<>();
        SceneFromMap.Upload failing = inspect -> {
            throw new CapabilityException(CapabilityException.Kind.PERMISSION, "No upload permission.");
        };

        assertThrows(CapabilityException.class, () -> SceneFromMap.create(form, failing, data -> {
            sent.add(data);
            return MAPPER.createObjectNode();
        }));
        assertTrue(sent.isEmpty());
    }

    @Test
    void anImageWithNoSizeStopsBeforeTheCreate() {
        SceneFromMap.Form form = SceneFromMap.Form.parse("Cave", "");
        List<Map<String, Object>> sent = new ArrayList<>();

        assertThrows(CapabilityException.class, () -> SceneFromMap.create(form,
            uploadOf("not an image at all".getBytes(), "x.png"), data -> {
                sent.add(data);
                return MAPPER.createObjectNode();
            }));
        assertTrue(sent.isEmpty());
    }

    @Test
    void aHeaderWithASideAboveTheLimitStopsBeforeTheCreate() {
        SceneFromMap.Form form = SceneFromMap.Form.parse("Cave", "");
        List<Map<String, Object>> sent = new ArrayList<>();

        for (byte[] image : List.of(png(Integer.MAX_VALUE, 100), png(100, SceneFromMap.MAX_SIDE + 1))) {
            CapabilityException refused = assertThrows(CapabilityException.class, () -> SceneFromMap.create(form,
                uploadOf(image, "x.png"), data -> {
                    sent.add(data);
                    return MAPPER.createObjectNode();
                }));
            assertTrue(refused.getMessage().contains("16384 pixels at most"), refused.getMessage());
        }
        assertTrue(sent.isEmpty());
    }

    @Test
    void aMapWithTheLongestSideMakesAScene() {
        SceneFromMap.Form form = SceneFromMap.Form.parse("Cave", "");
        List<Map<String, Object>> sent = new ArrayList<>();

        SceneFromMap.create(form, uploadOf(png(SceneFromMap.MAX_SIDE, SceneFromMap.MAX_SIDE), "x.png"), data -> {
            sent.add(data);
            return MAPPER.createObjectNode();
        });

        assertEquals(SceneFromMap.MAX_SIDE, sent.get(0).get("width"));
    }

    @Test
    void anAnswerWithNoPathStopsBeforeTheCreate() {
        SceneFromMap.Form form = SceneFromMap.Form.parse("Cave", "");
        List<Map<String, Object>> sent = new ArrayList<>();
        SceneFromMap.Upload noPath = inspect -> MAPPER.createObjectNode().put("success", true);

        assertThrows(CapabilityException.class, () -> SceneFromMap.create(form, noPath, data -> {
            sent.add(data);
            return MAPPER.createObjectNode();
        }));
        assertTrue(sent.isEmpty());
    }

    @Test
    void theFormReadsTheNameAndTheGrid() {
        assertEquals(SceneFromMap.DEFAULT_GRID, SceneFromMap.Form.parse("A", " ").grid());
        assertEquals(70, SceneFromMap.Form.parse(" A ", "70").grid());
        assertEquals("A", SceneFromMap.Form.parse(" A ", "70").name());
        assertNotNull(SceneFromMap.Form.parse("", "70").error());
        assertEquals("The grid size needs a whole number. You gave `ten`.", SceneFromMap.Form.parse("A", "ten").error());
        assertNotNull(SceneFromMap.Form.parse("A", "20").error());
        assertNotNull(SceneFromMap.Form.parse("A", "900").error());
    }

    @Test
    void theUploadedPathComesFromTheAnswerOrItsEnvelope() throws Exception {
        assertEquals("a/b.png", AttachmentInput.uploadedPath(MAPPER.readTree("{\"path\":\"a/b.png\"}")));
        assertEquals("a/b.png", AttachmentInput.uploadedPath(MAPPER.readTree("{\"data\":{\"path\":\"a/b.png\"}}")));
        assertNull(AttachmentInput.uploadedPath(MAPPER.readTree("{\"path\":\"\"}")));
    }

    @Test
    void theHeaderReaderMeasuresEachImageFormat() {
        assertEquals(new SceneFromMap.ImageSize(4200, 2800), SceneFromMap.imageSize(png(4200, 2800)));

        byte[] gif = {'G', 'I', 'F', '8', '9', 'a', (byte) 0x40, 0x01, (byte) 0xF0, 0x00, 0, 0};
        assertEquals(new SceneFromMap.ImageSize(320, 240), SceneFromMap.imageSize(gif));

        byte[] jpeg = {(byte) 0xFF, (byte) 0xD8,
            (byte) 0xFF, (byte) 0xE0, 0x00, 0x04, 0x00, 0x00,
            (byte) 0xFF, (byte) 0xC0, 0x00, 0x11, 0x08, 0x07, (byte) 0xD0, 0x0B, (byte) 0xB8, 0x03};
        assertEquals(new SceneFromMap.ImageSize(3000, 2000), SceneFromMap.imageSize(jpeg));

        byte[] webp = new byte[30];
        System.arraycopy("RIFF".getBytes(), 0, webp, 0, 4);
        System.arraycopy("WEBPVP8X".getBytes(), 0, webp, 8, 8);
        webp[24] = (byte) 0x0F; webp[25] = 0x0A;
        webp[27] = (byte) 0x9F; webp[28] = 0x05;
        assertEquals(new SceneFromMap.ImageSize(2576, 1440), SceneFromMap.imageSize(webp));

        byte[] lossless = new byte[30];
        System.arraycopy("RIFF".getBytes(), 0, lossless, 0, 4);
        System.arraycopy("WEBPVP8L".getBytes(), 0, lossless, 8, 8);
        lossless[20] = 0x2F;
        int w = 1999, h = 999;
        long bits = w | ((long) h << 14);
        lossless[21] = (byte) bits;
        lossless[22] = (byte) (bits >>> 8);
        lossless[23] = (byte) (bits >>> 16);
        lossless[24] = (byte) (bits >>> 24);
        assertEquals(new SceneFromMap.ImageSize(2000, 1000), SceneFromMap.imageSize(lossless));

        byte[] avif = new byte[48];
        System.arraycopy("ftypavif".getBytes(), 0, avif, 4, 8);
        System.arraycopy("ispe".getBytes(), 0, avif, 24, 4);
        put32(avif, 32, 1920);
        put32(avif, 36, 1080);
        assertEquals(new SceneFromMap.ImageSize(1920, 1080), SceneFromMap.imageSize(avif));

        assertNull(SceneFromMap.imageSize("plain text, not an image".getBytes()));
    }

    @Test
    void theControlIsForAGmWithBothScopes() {
        var action = SceneFromMap.ACTIONS.get(0);
        assertTrue(action.visibleTo(new MenuContext("g", "u", "f", true, null, Set.of("scene:write", "file:write"))));
        assertFalse(action.visibleTo(new MenuContext("g", "u", "f", true, null, Set.of("scene:write"))));
        assertFalse(action.visibleTo(new MenuContext("g", "u", "f", false, null, Set.of("scene:write", "file:write"))));
    }

    @Test
    void anUnknownJsonAnswerStillNamesTheScene() {
        JsonNode empty = MAPPER.createObjectNode();
        assertTrue(SceneFromMap.created(SceneFromMap.Form.parse("Cave", ""), empty).contains("**Cave**"));
    }
}
