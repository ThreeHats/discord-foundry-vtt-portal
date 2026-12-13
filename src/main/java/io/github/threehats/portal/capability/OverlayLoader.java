package io.github.threehats.portal.capability;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.menu.MenuHub;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Reads the two overlay files into typed records.
 *
 * <p>This class is the only place in the package that touches JSON. Everything
 * after it works on {@link CapabilityOverlay} and {@link ParamOverlay}, so a
 * caller never has to guess the shape of a node.
 *
 * <p>Both files accept two shapes. An object keyed by {@code operationId} is the
 * plain form. An object with a {@code capabilities} or {@code exclusions} key is
 * the wrapped form, which leaves room for the {@code complete} flag beside the
 * data. {@code CapabilityDriftTest} reads both shapes as well.
 *
 * <p>A malformed file stops the load with an {@link IllegalStateException} that
 * names the entry. A bad overlay is a build error, not a runtime surprise.
 */
public final class OverlayLoader {

    /** Classpath location of the hand-maintained overlay. */
    public static final String OVERLAY_RESOURCE = "capabilities/overlay.json";

    /** Classpath location of the ids the bot does not surface. */
    public static final String EXCLUSIONS_RESOURCE = "capabilities/capability-exclusions.json";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private OverlayLoader() {
    }

    /**
     * Reads both files from the classpath.
     *
     * <p>A missing file is not an error. The bot then surfaces nothing from that
     * file, and the drift test reports the gap.
     */
    public static OverlayDocument fromClasspath() {
        return parse(read(OVERLAY_RESOURCE), read(EXCLUSIONS_RESOURCE));
    }

    /**
     * Parses overlay text and exclusion text.
     *
     * @param overlayJson    the overlay file content, or null when it is absent
     * @param exclusionsJson the exclusion file content, or null when it is absent
     * @throws IllegalStateException when either file is malformed
     */
    public static OverlayDocument parse(String overlayJson, String exclusionsJson) {
        JsonNode overlayRoot = readTree(OVERLAY_RESOURCE, overlayJson);
        JsonNode exclusionRoot = readTree(EXCLUSIONS_RESOURCE, exclusionsJson);

        Map<String, CapabilityOverlay> entries = parseEntries(unwrap(overlayRoot, "capabilities"));
        Map<String, String> exclusions = parseExclusions(unwrap(exclusionRoot, "exclusions"));
        return new OverlayDocument(entries, exclusions);
    }

    // ---------------------------------------------------------------- entries

    private static Map<String, CapabilityOverlay> parseEntries(JsonNode root) {
        Map<String, CapabilityOverlay> out = new LinkedHashMap<>();
        if (root == null || !root.isObject()) {
            return out;
        }
        for (Map.Entry<String, JsonNode> field : root.properties()) {
            String id = field.getKey();
            try {
                out.put(id, parseEntry(id, field.getValue()));
            } catch (RuntimeException e) {
                throw new IllegalStateException(
                        OVERLAY_RESOURCE + " entry \"" + id + "\" is not usable: " + e.getMessage(), e);
            }
        }
        return out;
    }

    /**
     * Maps an overlay {@code hub} value onto a hub. {@link MenuHub#HELP} lists no capability,
     * thus the overlay cannot name it.
     */
    private static MenuHub hub(String value) {
        return MenuHub.byId(value == null ? null : value.trim())
                .filter(hub -> hub != MenuHub.HELP)
                .orElseThrow(() -> new IllegalArgumentException("\"" + value + "\" is not a hub. Use one of: "
                        + Arrays.stream(MenuHub.values()).filter(hub -> hub != MenuHub.HELP)
                                .map(MenuHub::id).collect(Collectors.joining(", "))));
    }

    private static CapabilityOverlay parseEntry(String id, JsonNode node) {
        if (!node.isObject()) {
            throw new IllegalArgumentException("the value must be an object");
        }
        return new CapabilityOverlay(
                id,
                hub(text(node, "hub")),
                text(node, "group"),
                text(node, "label"),
                AccessLevel.fromJson(text(node, "access")),
                text(node, "system"),
                RenderKind.fromJson(text(node, "render")),
                parseParams(node.get("params")),
                parseFollowUp(node.get("followUp")),
                parseHidden(node));
    }

    /** The reason of a hidden entry, or null for an entry that the menus list. */
    private static String parseHidden(JsonNode node) {
        boolean hidden = node.path("hidden").asBoolean(false);
        String reason = text(node, "hiddenReason");
        if (hidden && reason == null) {
            throw new IllegalArgumentException("a hidden entry needs a \"hiddenReason\"");
        }
        if (!hidden && reason != null) {
            throw new IllegalArgumentException("\"hiddenReason\" needs \"hidden\": true");
        }
        return reason;
    }

    private static CapabilityOverlay.FollowUp parseFollowUp(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isObject()) {
            throw new IllegalArgumentException("\"followUp\" must be an object");
        }
        return new CapabilityOverlay.FollowUp(
                text(node, "capability"),
                text(node, "path"),
                text(node, "param"),
                text(node, "label"));
    }

    private static Map<String, ParamOverlay> parseParams(JsonNode node) {
        Map<String, ParamOverlay> out = new LinkedHashMap<>();
        if (node == null || !node.isObject()) {
            return out;
        }
        for (Map.Entry<String, JsonNode> field : node.properties()) {
            String name = field.getKey();
            JsonNode value = field.getValue();
            if (!value.isObject()) {
                throw new IllegalArgumentException("parameter " + name + " must be an object");
            }
            out.put(name, new ParamOverlay(
                    name,
                    ParamSource.fromJson(text(value, "from")),
                    text(value, "label"),
                    text(value, "choices"),
                    text(value, "source"),
                    text(value, "value"),
                    value.path("optional").asBoolean(false),
                    value.path("escapeHtml").asBoolean(false),
                    parseKeys(name, value.get("keys")),
                    value.path("count").asInt(0)));
        }
        return out;
    }

    private static List<ParamOverlay.ObjectKey> parseKeys(String param, JsonNode node) {
        List<ParamOverlay.ObjectKey> out = new ArrayList<>();
        if (node == null || node.isNull()) {
            return out;
        }
        if (!node.isArray()) {
            throw new IllegalArgumentException("parameter " + param + " must give \"keys\" as a list");
        }
        for (JsonNode key : node) {
            if (!key.isObject()) {
                throw new IllegalArgumentException("each key of parameter " + param + " must be an object");
            }
            out.add(new ParamOverlay.ObjectKey(
                    text(key, "key"),
                    text(key, "label"),
                    bound(param, key, "min"),
                    bound(param, key, "max"),
                    key.path("whole").asBoolean(false)));
        }
        return out;
    }

    private static Double bound(String param, JsonNode key, String field) {
        JsonNode value = key.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isNumber()) {
            throw new IllegalArgumentException("parameter " + param + " has a key whose \"" + field
                    + "\" is not a number");
        }
        return value.asDouble();
    }

    // ------------------------------------------------------------- exclusions

    private static Map<String, String> parseExclusions(JsonNode root) {
        Map<String, String> out = new LinkedHashMap<>();
        if (root == null || !root.isObject()) {
            return out;
        }
        for (Map.Entry<String, JsonNode> field : root.properties()) {
            String reason = field.getValue().isTextual() ? field.getValue().asText() : "";
            if (reason.isBlank()) {
                throw new IllegalStateException(EXCLUSIONS_RESOURCE + " entry \"" + field.getKey()
                        + "\" has no reason. An exclusion is a decision, and the next reader must see why");
            }
            out.put(field.getKey(), reason);
        }
        return out;
    }

    // ---------------------------------------------------------------- helpers

    /** Descends into the wrapper key when the file uses the wrapped shape. */
    private static JsonNode unwrap(JsonNode root, String wrapper) {
        if (root == null) {
            return null;
        }
        JsonNode wrapped = root.get(wrapper);
        return wrapped != null && wrapped.isObject() ? wrapped : root;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isTextual() || value.asText().isBlank()) {
            return null;
        }
        return value.asText().trim();
    }

    private static JsonNode readTree(String resource, String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return MAPPER.readTree(json);
        } catch (IOException e) {
            throw new IllegalStateException(resource + " is not valid JSON: " + e.getMessage(), e);
        }
    }

    private static String read(String resource) {
        ClassLoader loader = Thread.currentThread().getContextClassLoader();
        if (loader == null) {
            loader = OverlayLoader.class.getClassLoader();
        }
        try (InputStream in = loader.getResourceAsStream(resource)) {
            if (in == null) {
                return null;
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to read " + resource + " from the classpath", e);
        }
    }
}
