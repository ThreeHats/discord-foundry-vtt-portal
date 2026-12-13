package io.github.threehats.portal.menu.feed;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.MissingNode;
import io.github.threehats.portal.relay.FoundryRelayClient;

import java.util.Map;

/**
 * Finds the list inside a relay answer.
 *
 * <p>The relay sends the answer of the Foundry module without a change, and the module uses
 * a different shape for each collection. {@code /users} answers with {@code data} and an
 * array. {@code /playlists} answers with {@code data} and a {@code playlists} key.
 * {@code /macros} answers with a {@code macros} key and no envelope at all.
 *
 * <p>{@link FoundryRelayClient#unwrap} removes the envelope. This class finds the array
 * after that step, and it looks in the answer itself as well. A caller therefore names the
 * keys it expects and gets an array or nothing.
 */
public final class RelayJson {

    private RelayJson() {}

    /**
     * The array of a relay answer.
     *
     * <p>The method reads, in order: the answer itself when it is an array, each named key
     * of the unwrapped answer, each named key of the raw answer, and last the first array
     * that the unwrapped answer holds. An answer with no array gives a missing node, and a
     * {@code for} loop over a missing node runs no step.
     *
     * @param response the raw relay answer
     * @param keys     the field names that hold the array, in order of preference
     */
    public static JsonNode collection(JsonNode response, String... keys) {
        if (response == null || response.isMissingNode() || response.isNull()) {
            return MissingNode.getInstance();
        }
        JsonNode body = FoundryRelayClient.unwrap(response);
        if (body != null && body.isArray()) {
            return body;
        }
        JsonNode found = named(body, keys);
        if (found != null) {
            return found;
        }
        found = named(response, keys);
        if (found != null) {
            return found;
        }
        return firstArray(body);
    }

    /**
     * The object of a relay answer, with the envelope removed.
     *
     * <p>Use this for an answer that carries one document, such as {@code /world-info}.
     */
    public static JsonNode object(JsonNode response) {
        if (response == null || response.isMissingNode() || response.isNull()) {
            return MissingNode.getInstance();
        }
        JsonNode body = FoundryRelayClient.unwrap(response);
        return body == null ? MissingNode.getInstance() : body;
    }

    /** The first field of the node that holds text, or null when no field does. */
    public static String text(JsonNode node, String... fields) {
        if (node == null) {
            return null;
        }
        for (String field : fields) {
            JsonNode value = node.get(field);
            if (value != null && value.isValueNode() && !value.asText().isBlank()
                    && !"null".equals(value.asText())) {
                return value.asText();
            }
        }
        return null;
    }

    private static JsonNode named(JsonNode node, String... keys) {
        if (node == null || !node.isObject() || keys == null) {
            return null;
        }
        for (String key : keys) {
            JsonNode value = node.get(key);
            if (value != null && value.isArray()) {
                return value;
            }
        }
        return null;
    }

    private static JsonNode firstArray(JsonNode node) {
        if (node == null || !node.isObject()) {
            return MissingNode.getInstance();
        }
        for (Map.Entry<String, JsonNode> field : node.properties()) {
            if (field.getValue().isArray()) {
                return field.getValue();
            }
        }
        return MissingNode.getInstance();
    }
}
