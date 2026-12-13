package io.github.threehats.portal.capability;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.menu.MenuHub;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * The hand-maintained half of one capability.
 *
 * <p>The OpenAPI document cannot say where an operation belongs in Discord, who
 * may run it, or how to show the answer. One overlay entry says all of that. See
 * {@code docs/OVERLAY-SCHEMA.md} for the file format.
 *
 * @param id     the {@code operationId} of the generated capability
 * @param hub    the slash command that hosts the entry
 * @param group  the second level menu label inside the hub
 * @param label  the text the user reads
 * @param access how much authority the entry asks for
 * @param system the game system id the entry needs, or null for any system
 * @param render which renderer formats the answer
 * @param params one entry per input the bot fills or collects, keyed by wire name
 * @param followUp a second capability that the answer can run with one of its values, or null
 * @param hiddenReason why no menu lists the entry, or null for an entry that the menus list.
 *               A hidden entry runs only from a control or a follow-up button
 */
public record CapabilityOverlay(
        String id,
        MenuHub hub,
        String group,
        String label,
        AccessLevel access,
        String system,
        RenderKind render,
        Map<String, ParamOverlay> params,
        FollowUp followUp,
        String hiddenReason) {

    public CapabilityOverlay {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(hub, "hub");
        if (group == null || group.isBlank()) {
            throw new IllegalArgumentException(id + " needs a \"group\"");
        }
        if (label == null || label.isBlank()) {
            throw new IllegalArgumentException(id + " needs a \"label\"");
        }
        access = access == null ? AccessLevel.DEFAULT : access;
        render = render == null ? RenderKind.DEFAULT : render;
        system = system == null || system.isBlank() ? null : system;
        params = params == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(params));
        hiddenReason = hiddenReason == null || hiddenReason.isBlank() ? null : hiddenReason.trim();
    }

    /** An entry whose answer runs no second capability. */
    public CapabilityOverlay(String id, MenuHub hub, String group, String label, AccessLevel access,
                             String system, RenderKind render, Map<String, ParamOverlay> params) {
        this(id, hub, group, label, access, system, render, params, null, null);
    }

    /** An entry that the menus list, with a follow-up button or none. */
    public CapabilityOverlay(String id, MenuHub hub, String group, String label, AccessLevel access,
                             String system, RenderKind render, Map<String, ParamOverlay> params,
                             FollowUp followUp) {
        this(id, hub, group, label, access, system, render, params, followUp, null);
    }

    /**
     * A button on the answer that runs a second capability with one value of the answer.
     *
     * <p>For example, the answer of a roll request holds its id, and the button reads the
     * status of that request. The button runs the second capability through the same access
     * and scope checks as the menu.
     *
     * @param capability the {@code operationId} that the button runs
     * @param path       where the value is in the answer, as keys joined with dots
     * @param param      the wire name of the second capability that gets the value
     * @param label      the text of the button, or null to use the label of the second capability
     */
    public record FollowUp(String capability, String path, String param, String label) {

        public FollowUp {
            if (capability == null || capability.isBlank()) {
                throw new IllegalArgumentException("a follow-up needs a \"capability\"");
            }
            if (path == null || path.isBlank()) {
                throw new IllegalArgumentException("a follow-up needs a \"path\"");
            }
            capability = capability.trim();
            path = path.trim();
            param = param == null || param.isBlank() ? path.substring(path.lastIndexOf('.') + 1) : param.trim();
            label = label == null || label.isBlank() ? null : label.trim();
        }

        /**
         * The value at {@link #path} in an answer, or null when the answer holds no text or
         * number there.
         */
        public String valueIn(JsonNode answer) {
            JsonNode node = answer;
            for (String key : path.split("\\.")) {
                if (node == null || !node.isObject()) {
                    return null;
                }
                node = node.get(key);
            }
            if (node == null || !(node.isTextual() || node.isNumber())) {
                return null;
            }
            String text = node.asText().trim();
            return text.isEmpty() ? null : text;
        }
    }

    /** What the overlay says about one parameter, or null when it lists none. */
    public ParamOverlay param(String name) {
        return params.get(name);
    }

    /** True when no menu, quick button or autocomplete list shows the entry. */
    public boolean hidden() {
        return hiddenReason != null;
    }

    /**
     * True when the entry belongs in the menu of a world that runs the given system.
     *
     * <p>An unknown world system shows every entry. Hiding on a guess would take
     * the whole 5e menu away from a 5e world whose system id never arrived.
     *
     * @param worldSystem the system id of the connected world, or null when unknown
     */
    public boolean appliesTo(String worldSystem) {
        return system == null || worldSystem == null || worldSystem.isBlank() || system.equals(worldSystem);
    }
}
