package io.github.threehats.portal.capability;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * The relay API key scopes this guild holds.
 *
 * <p>The bot stores the approved list at pairing. It reads the list again with
 * {@code GET /key} at start-up and every 6 hours. It also reads it after the relay
 * refuses a call for a missing scope. The {@link #unknown()} value means that the
 * bot has no list for the guild yet. {@link #grants} then passes, but the executor
 * refuses every GM and destructive capability. The bot enforces an explicit set.
 * An empty explicit set grants nothing.
 *
 * @param scopes the approved scopes, empty when the set is unknown
 * @param known  true when the set is the real approved list
 */
public record GrantedScopes(Set<String> scopes, boolean known) {

    private static final GrantedScopes UNKNOWN = new GrantedScopes(Set.of(), false);

    public GrantedScopes {
        scopes = scopes == null ? Set.of() : Set.copyOf(new LinkedHashSet<>(scopes));
    }

    /** The bot has no scope list for the key yet. See the class comment for what it refuses. */
    public static GrantedScopes unknown() {
        return UNKNOWN;
    }

    /** The approved scope list, as the relay reported it. */
    public static GrantedScopes of(Collection<String> scopes) {
        return new GrantedScopes(scopes == null ? Set.of() : new LinkedHashSet<>(scopes), true);
    }

    /** The approved scope list, as the relay reported it. */
    public static GrantedScopes of(String... scopes) {
        return of(Set.of(scopes));
    }

    /** A key that holds nothing. Every gated capability refuses. */
    public static GrantedScopes none() {
        return new GrantedScopes(Set.of(), true);
    }

    /**
     * True when the key may run a call that the relay gates behind the scope.
     *
     * @param scope the scope the relay demands, or null when it gates nothing
     */
    public boolean grants(String scope) {
        if (scope == null || scope.isBlank()) {
            return true;
        }
        return !known || scopes.contains(scope);
    }
}
