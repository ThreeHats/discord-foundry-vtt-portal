package io.github.threehats.portal.capability;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * What the relay answered, normalized and ready for a renderer.
 *
 * <p>A JSON answer arrives through {@code FoundryRelayClient.unwrap}, so the
 * payload is the result itself and not the envelope around it. A binary answer
 * arrives as bytes, for the four operations that send an image or a file.
 *
 * <p>The byte array is held, not copied. The array can be several megabytes, and
 * one renderer reads it once. Do not change it in place, and note that the
 * generated {@code equals} compares the reference.
 *
 * @param capabilityId the operation that ran
 * @param render       which renderer formats the payload
 * @param json         the JSON payload, or null for a binary answer
 * @param bytes        the raw bytes, or null for a JSON answer
 */
public record CapabilityResult(String capabilityId, RenderKind render, JsonNode json, byte[] bytes) {

    /** A normalized JSON answer. */
    public static CapabilityResult ofJson(String capabilityId, RenderKind render, JsonNode json) {
        return new CapabilityResult(capabilityId, render, json, null);
    }

    /** A raw answer from one of the four binary operations. */
    public static CapabilityResult ofBytes(String capabilityId, RenderKind render, byte[] bytes) {
        return new CapabilityResult(capabilityId, render, null, bytes);
    }

    /** True when the renderer must build an attachment. */
    public boolean isBinary() {
        return bytes != null;
    }
}
