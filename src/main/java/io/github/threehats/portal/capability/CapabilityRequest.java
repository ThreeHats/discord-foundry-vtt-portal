package io.github.threehats.portal.capability;

import io.github.threehats.portal.persistence.GuildConfig;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Everything one relay call needs.
 *
 * <p>The user interface fills this after it collects the answers. The values map
 * is keyed by wire name and holds text, because every answer arrives from
 * Discord as text. {@link CapabilityExecutor} turns the text into the type the
 * relay wants.
 *
 * <p>The map does not hold {@code userId}. The executor attaches that from
 * {@link #foundryUserId()}, and no caller may set it by hand. See
 * {@code docs/OVERLAY-SCHEMA.md}.
 *
 * @param capability the generated operation
 * @param overlay    the overlay entry, which supplies the label and the fixed values
 * @param guild      the relay URL, API key and client id of this Discord server
 * @param link       the verified link of the invoking user, or null when the user has none
 * @param scopes     the scopes the guild API key holds
 * @param values     collected answers, keyed by wire name
 */
public record CapabilityRequest(
        Capability capability,
        CapabilityOverlay overlay,
        GuildConfig guild,
        CallerLink link,
        GrantedScopes scopes,
        Map<String, String> values) {

    public CapabilityRequest {
        Objects.requireNonNull(capability, "capability");
        Objects.requireNonNull(overlay, "overlay");
        Objects.requireNonNull(guild, "guild");
        scopes = scopes == null ? GrantedScopes.unknown() : scopes;
        values = values == null ? Map.of() : Map.copyOf(new LinkedHashMap<>(values));
    }

    /** Builds a request from a registry entry. The link decides what the executor allows. */
    public static CapabilityRequest of(
            CapabilityEntry entry,
            GuildConfig guild,
            CallerLink link,
            GrantedScopes scopes,
            Map<String, String> values) {
        Objects.requireNonNull(entry, "entry");
        return new CapabilityRequest(entry.capability(), entry.overlay(), guild, link, scopes, values);
    }

    /** True when the invoking user has a link that the executor accepts. */
    public boolean isLinked() {
        return link != null && link.valid();
    }

    /** The Foundry user id of a valid link, or null. */
    public String foundryUserId() {
        return isLinked() ? link.foundryUserId() : null;
    }

    /** The level the caller holds. A request with no valid link holds the lowest level. */
    public AccessLevel callerAccessOrPlayer() {
        return isLinked() ? link.access() : AccessLevel.PLAYER;
    }

    /** The text the user reads for this action. */
    public String label() {
        return overlay.label();
    }
}
