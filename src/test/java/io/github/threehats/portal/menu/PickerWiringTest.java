package io.github.threehats.portal.menu;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.capability.Capability;
import io.github.threehats.portal.capability.ParamSpec;
import io.github.threehats.portal.capability.generated.GeneratedCapabilities;
import io.github.threehats.portal.menu.feed.RelayPickerFeeds;
import io.github.threehats.portal.menu.feed.TextPickers;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Joins the overlay to the picker feeds, in both directions.
 *
 * <p>A feed and the overlay entry that reads it live in different files, so the two can
 * drift apart in silence. Both directions have gone wrong before. An overlay entry named a
 * feed that no class served, and the picker then drew an empty list. A feed was written,
 * tested and named by nothing, and eight capabilities went on asking the reader to type a
 * document uuid while the list of documents sat unused.
 *
 * <p>The tests here close both gaps, and a third one beside them: an overlay entry that
 * names a parameter the relay operation does not declare is dropped without a word, because
 * the plan walks the operation and looks the overlay up, not the other way round.
 */
class PickerWiringTest {

    private static final String OVERLAY_RESOURCE = "capabilities/overlay.json";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final JsonNode CAPABILITIES = overlay();

    // ----------------------------------------------------------------- feeds

    @Test
    @DisplayName("every picker source the overlay names is a feed the bot serves")
    void overlayNamesOnlyRealFeeds() {
        Set<String> known = new LinkedHashSet<>(RelayPickerFeeds.names());
        Map<String, String> unknown = new TreeMap<>();
        forEachPick((id, param, source) -> {
            if (!known.contains(source)) {
                unknown.put(id + "#" + param, source);
            }
        });
        assertTrue(unknown.isEmpty(),
                "these overlay parameters name a picker feed that RelayPickerFeeds does not serve, "
                        + "so the list draws empty:\n  " + unknown);
    }

    @Test
    @DisplayName("every feed the bot serves is reachable from a menu")
    void everyFeedIsReachable() {
        Set<String> named = new TreeSet<>();
        forEachPick((id, param, source) -> named.add(source));
        named.addAll(TextPickers.byNameRules().values());
        named.addAll(TextPickers.byCapabilityRules().values());

        Set<String> unreachable = new TreeSet<>(RelayPickerFeeds.names());
        unreachable.removeAll(named);
        assertTrue(unreachable.isEmpty(),
                "these feeds are built and tested, and no overlay entry and no TextPickers rule "
                        + "reads one. Wire each to the parameter it answers, or delete it:\n  "
                        + unreachable);
    }

    // ------------------------------------------------------------ parameters

    @Test
    @DisplayName("every overlay parameter is an input of its relay operation")
    void overlayNamesOnlyRealParameters() {
        Set<String> stale = new TreeSet<>();
        for (Map.Entry<String, JsonNode> entry : CAPABILITIES.properties()) {
            Capability capability = GeneratedCapabilities.byId(entry.getKey());
            if (capability == null) {
                continue;
            }
            Set<String> inputs = new LinkedHashSet<>();
            for (ParamSpec spec : capability.params()) {
                inputs.add(spec.name());
            }
            for (Map.Entry<String, JsonNode> param : entry.getValue().path("params").properties()) {
                if (!inputs.contains(param.getKey())) {
                    stale.add(entry.getKey() + "#" + param.getKey());
                }
            }
        }
        assertTrue(stale.isEmpty(),
                "the relay operation declares no input of that name, so the value never leaves the "
                        + "bot. The plan walks the operation and reads the overlay, thus the entry is "
                        + "dropped in silence:\n  " + stale);
    }

    // -------------------------------------------------------------- wirings

    @Test
    @DisplayName("a document uuid comes from the list of documents")
    void everyDocumentUuidIsPicked() {
        assertEquals(RelayPickerFeeds.DOCUMENTS, source("post_kill", "uuid"),
                "post_kill asks the reader to type a document uuid");
    }

    @Test
    @DisplayName("a token name comes from the tokens of the active scene")
    void everyTokenNameIsPicked() {
        assertEquals(RelayPickerFeeds.SCENE_TOKEN_NAMES, source("get_measure_distance", "originName"));
        assertEquals(RelayPickerFeeds.SCENE_TOKEN_NAMES, source("get_measure_distance", "targetName"));
    }

    @Test
    @DisplayName("a sheet value comes from the sheet of the invoking user")
    void everySheetValueIsPicked() {
        assertEquals(RelayPickerFeeds.ACTOR_SPELL_NAMES, source("post_dnd5e_prepare_spell", "spellName"));
        // The relay counts a feat as a feature and not as an item, so a picker over the items
        // alone can never reach one, and /feature reset has no way to run.
        assertEquals(RelayPickerFeeds.ACTOR_ABILITIES, source("post_dnd5e_modify_item_charges", "itemUuid"));
        // A condition has a status id. Every other effect is reachable only by its own id.
        assertEquals(RelayPickerFeeds.ACTOR_EFFECTS, source("delete_effects", "effectId"));
    }

    @Test
    @DisplayName("an audio path comes from the playlists of the world")
    void everyWorldValueIsPicked() {
        assertEquals(RelayPickerFeeds.SOUNDS, source("post_play_sound", "src"));
        assertEquals(RelayPickerFeeds.SOUNDS, source("post_stop_sound", "src"));
    }

    @Test
    @DisplayName("a list of token uuids comes from a multi select over the tokens")
    void everyTokenListIsPicked() {
        // The GM adds the tokens of the active scene to the encounter.
        assertEquals(RelayPickerFeeds.SCENE_TOKENS, multiSource("post_add_to_encounter", "uuids"));
    }

    // ---------------------------------------------------------------- reading

    /** What a caller does with one picker parameter of the overlay, single or multi. */
    private interface PickVisitor {
        void accept(String capabilityId, String parameter, String source);
    }

    private static void forEachPick(PickVisitor visitor) {
        for (Map.Entry<String, JsonNode> entry : CAPABILITIES.properties()) {
            for (Map.Entry<String, JsonNode> param : entry.getValue().path("params").properties()) {
                String from = param.getValue().path("from").asText(null);
                if ("pick".equals(from) || "multi".equals(from)) {
                    visitor.accept(entry.getKey(), param.getKey(),
                            param.getValue().path("source").asText(null));
                }
            }
        }
    }

    /** The feed of one overlay parameter, or null when the entry does not pick. */
    private static String source(String capabilityId, String parameter) {
        JsonNode param = CAPABILITIES.path(capabilityId).path("params").path(parameter);
        return "pick".equals(param.path("from").asText(null))
                ? param.path("source").asText(null) : null;
    }

    /** The feed of one multi select parameter, or null when the entry is not a multi select. */
    private static String multiSource(String capabilityId, String parameter) {
        JsonNode param = CAPABILITIES.path(capabilityId).path("params").path(parameter);
        return "multi".equals(param.path("from").asText(null))
                ? param.path("source").asText(null) : null;
    }

    private static JsonNode overlay() {
        try (InputStream in = Thread.currentThread().getContextClassLoader()
                .getResourceAsStream(OVERLAY_RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException(OVERLAY_RESOURCE + " is not on the classpath");
            }
            JsonNode root = MAPPER.readTree(in);
            JsonNode wrapped = root.get("capabilities");
            return wrapped != null && wrapped.isObject() ? wrapped : root;
        } catch (IOException e) {
            throw new IllegalStateException("Failed to read " + OVERLAY_RESOURCE, e);
        }
    }
}
