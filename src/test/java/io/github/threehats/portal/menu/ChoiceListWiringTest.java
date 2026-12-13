package io.github.threehats.portal.menu;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.menu.feed.ChoiceListSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Joins the fixed lists of {@code choices.json} to the overlay entries that name them.
 *
 * <p>A list that no entry names never reaches a menu, and its options go stale in silence.
 */
class ChoiceListWiringTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    @DisplayName("every fixed choice list is named by an overlay entry")
    void everyFixedListIsNamed() {
        Set<String> named = new TreeSet<>();
        JsonNode overlay = read("capabilities/overlay.json");
        JsonNode capabilities = overlay.has("capabilities") ? overlay.get("capabilities") : overlay;
        for (Map.Entry<String, JsonNode> entry : capabilities.properties()) {
            for (Map.Entry<String, JsonNode> param : entry.getValue().path("params").properties()) {
                String choices = param.getValue().path("choices").asText(null);
                if (choices != null) {
                    named.add(choices);
                }
            }
        }

        Set<String> unnamed = new TreeSet<>();
        for (Map.Entry<String, JsonNode> list : read(ChoiceListSource.RESOURCE).path("lists").properties()) {
            if (!isNamed(list.getKey(), named)) {
                unnamed.add(list.getKey());
            }
        }
        assertTrue(unnamed.isEmpty(),
                "no overlay entry names these lists, so no menu shows them. Name each in the "
                        + "overlay, or delete it:\n  " + unnamed);
    }

    /** True when an entry names the list, directly or with the game system token. */
    private static boolean isNamed(String list, Set<String> named) {
        if (named.contains(list)) {
            return true;
        }
        int dot = list.indexOf('.');
        if (dot < 0) {
            return false;
        }
        String system = list.substring(0, dot);
        for (String name : named) {
            if (name.contains(RegistryCatalog.SYSTEM_TOKEN)
                    && name.replace(RegistryCatalog.SYSTEM_TOKEN, system).equals(list)) {
                return true;
            }
        }
        return false;
    }

    private static JsonNode read(String resource) {
        try (InputStream in = Thread.currentThread().getContextClassLoader().getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalStateException(resource + " is not on the classpath");
            }
            return MAPPER.readTree(in);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to read " + resource, e);
        }
    }
}
