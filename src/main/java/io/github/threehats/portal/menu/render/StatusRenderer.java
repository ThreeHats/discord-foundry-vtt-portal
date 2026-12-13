package io.github.threehats.portal.menu.render;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.format.EmbedFactory;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * A short confirmation line.
 *
 * <p>Most write operations answer with little more than a success flag. The card therefore
 * states what happened in one line, and it does not print the raw answer.
 */
public final class StatusRenderer {

    /** The key of the list of values that did not work. */
    private static final String FAILED = "failed";

    /**
     * The keys of the list of values that worked. Each operation that answers with a
     * {@code failed} list uses one of them.
     */
    private static final String[] DONE = {"targeted", "removed", "added", "updated", "users", "characters"};

    /** The most reasons that one card names. */
    private static final int MAX_REASONS = 5;

    private StatusRenderer() {}

    /** A confirmation with a heading and a line. */
    public static RenderResult ok(String title, String message) {
        return RenderResult.of(EmbedFactory.success(
            EmbedLimits.trim(title, EmbedLimits.MAX_TITLE),
            EmbedLimits.trim(message, EmbedLimits.MAX_DESCRIPTION)));
    }

    /** A failure with a heading and a line. */
    public static RenderResult failed(String title, String message) {
        return RenderResult.of(EmbedFactory.error(
            EmbedLimits.trim(title, EmbedLimits.MAX_TITLE),
            EmbedLimits.trim(message, EmbedLimits.MAX_DESCRIPTION)));
    }

    /**
     * Reads a relay answer and states the outcome.
     *
     * <p>An answer with {@code "success": false} gives the failure card. Some operations act
     * on a list and answer with a {@code failed} list of the values that did not work. When
     * that list holds a value, the card names the reasons, and when the answer names no value
     * that worked, the card is a failure. An answer whose only text is an {@code error} also
     * gives the failure card. Every other answer gives the confirmation card, with the
     * {@code message} of the answer when it holds one.
     */
    public static RenderResult render(JsonNode node, String title) {
        String message = message(node);
        String error = errorText(node);
        if (node != null && node.has("success") && !node.get("success").asBoolean(true)) {
            String reason = message != null ? message : error;
            return failed(title, reason == null ? "The relay refused the request." : reason);
        }
        JsonNode outcome = outcome(node);
        if (outcome != null) {
            JsonNode failures = outcome.get(FAILED);
            String reasons = reasons(failures);
            int done = doneCount(outcome);
            if (done == 0) {
                return failed(title, "Nothing changed. " + reasons);
            }
            String failedLine = "Failed for " + failures.size() + ": " + reasons;
            // An answer that names no value that worked is not a success.
            return done > 0 ? ok(title, "Done for " + done + ". " + failedLine) : failed(title, failedLine);
        }
        if (message == null && error != null) {
            return failed(title, error);
        }
        String path = savedPath(node);
        if (message == null && path != null) {
            return ok(title, "Done. The file is at `" + path + "` in Foundry.");
        }
        return ok(title, message == null ? "Done." : message);
    }

    /** The Foundry path of a file that the call saved, from {@code path}, or null. */
    private static String savedPath(JsonNode node) {
        if (node == null) {
            return null;
        }
        for (JsonNode candidate : new JsonNode[] {node, node.path("data")}) {
            JsonNode path = candidate.get("path");
            if (path != null && path.isTextual() && !path.asText().isBlank()) {
                return path.asText();
            }
        }
        return null;
    }

    /** The object that holds a {@code failed} list with a value, or null when there is none. */
    private static JsonNode outcome(JsonNode node) {
        if (node == null) {
            return null;
        }
        for (JsonNode candidate : new JsonNode[] {node, node.path("data")}) {
            JsonNode failures = candidate.get(FAILED);
            if (failures != null && failures.isArray() && !failures.isEmpty()) {
                return candidate;
            }
        }
        return null;
    }

    /** How many values worked, or -1 when the answer does not say. */
    private static int doneCount(JsonNode outcome) {
        for (String key : DONE) {
            JsonNode list = outcome.get(key);
            if (list != null && list.isArray()) {
                return list.size();
            }
        }
        return -1;
    }

    /** The different reasons of a failed list, joined with semicolons. */
    private static String reasons(JsonNode failures) {
        Set<String> out = new LinkedHashSet<>();
        for (JsonNode one : failures) {
            String reason = one.isValueNode() ? one.asText() : one.path("reason").asText(one.path("error").asText(""));
            if (!reason.isBlank()) {
                out.add(reason);
            }
        }
        if (out.isEmpty()) {
            return "the relay gave no reason.";
        }
        List<String> shown = new ArrayList<>(out).subList(0, Math.min(out.size(), MAX_REASONS));
        String more = out.size() > MAX_REASONS ? " and " + (out.size() - MAX_REASONS) + " more" : "";
        return String.join("; ", shown) + more + ".";
    }

    private static String message(JsonNode node) {
        if (node == null) {
            return null;
        }
        for (String key : new String[] {"message", "status", "result"}) {
            String text = text(node, key);
            if (text != null) {
                return text;
            }
        }
        return null;
    }

    /**
     * The {@code error} text of an answer, or null. Only a text names an error: an answer
     * that worked can hold {@code "error": null} or {@code "error": false}.
     */
    private static String errorText(JsonNode node) {
        return node == null || !node.path("error").isTextual() ? null : text(node, "error");
    }

    private static String text(JsonNode node, String key) {
        JsonNode value = node.get(key);
        return value != null && value.isValueNode() && !value.asText().isBlank() ? value.asText() : null;
    }
}
