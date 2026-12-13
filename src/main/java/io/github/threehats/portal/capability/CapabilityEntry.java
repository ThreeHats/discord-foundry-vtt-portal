package io.github.threehats.portal.capability;

import io.github.threehats.portal.menu.MenuHub;

import java.util.Objects;

/**
 * One relay operation the bot surfaces, with everything a menu and a form need.
 *
 * <p>The registry hands these out. The generated half comes from the OpenAPI
 * document. The overlay half comes from {@code capabilities/overlay.json}. The plan is
 * derived once, at load, because it never changes.
 *
 * @param capability the generated operation
 * @param overlay    the hand-maintained entry for it
 * @param plan       what the user interface must collect
 */
public record CapabilityEntry(Capability capability, CapabilityOverlay overlay, ParamPlan plan) {

    public CapabilityEntry {
        Objects.requireNonNull(capability, "capability");
        Objects.requireNonNull(overlay, "overlay");
        Objects.requireNonNull(plan, "plan");
    }

    /** Pairs a generated operation with its overlay entry and works out the plan. */
    public static CapabilityEntry of(Capability capability, CapabilityOverlay overlay) {
        return new CapabilityEntry(capability, overlay, ParamPlan.of(capability, overlay));
    }

    /** The {@code operationId}, which is unique across the registry. */
    public String id() {
        return capability.id();
    }

    /** The slash command that hosts the entry. */
    public MenuHub hub() {
        return overlay.hub();
    }

    /** The second level menu label inside the hub. */
    public String group() {
        return overlay.group();
    }

    /** The text the user reads. */
    public String label() {
        return overlay.label();
    }

    /** True when no menu lists the entry, and only a control or a follow-up runs it. */
    public boolean hidden() {
        return overlay.hidden();
    }

    /** The summary from the OpenAPI document, for a menu description line. */
    public String summary() {
        return capability.summary();
    }

    /** How much authority the entry asks for. */
    public AccessLevel access() {
        return overlay.access();
    }

    /** Which renderer formats the answer. */
    public RenderKind render() {
        return overlay.render();
    }

    /** The API key scope the relay demands, or null when it gates nothing. */
    public String scope() {
        return capability.scope();
    }

    /** True when the answer is bytes, so the renderer gets an attachment. */
    public boolean binary() {
        return capability.binaryResponse();
    }

    /** True when the bot must ask the user to confirm first. */
    public boolean requiresConfirm() {
        return overlay.access().requiresConfirm();
    }

    /** Method and path, for a log line. */
    public String signature() {
        return capability.signature();
    }
}
