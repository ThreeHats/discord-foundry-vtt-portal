package io.github.threehats.portal.capability;

import java.util.Objects;

/**
 * One input of a {@link Capability}, as the relay's OpenAPI document declares it.
 *
 * <p>The document carries no {@code enum} anywhere, so the choice list for a
 * parameter such as a skill id or a condition id is not here. That comes from
 * the hand-maintained overlay, or from a live relay call.
 *
 * @param name        the wire name, used verbatim as the query key, path
 *                    placeholder, header name or body property
 * @param type        the JSON Schema type of the value
 * @param required    whether the relay rejects the call without it
 * @param in          where the value travels
 * @param description the spec's description, or an empty string
 */
public record ParamSpec(String name, ParamType type, boolean required, In in, String description) {

    public ParamSpec {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(in, "in");
        description = description == null ? "" : description;
    }
}
