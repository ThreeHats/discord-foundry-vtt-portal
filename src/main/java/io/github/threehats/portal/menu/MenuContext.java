package io.github.threehats.portal.menu;

import io.github.threehats.portal.capability.AccessLevel;

import java.util.Set;

/**
 * What the menu knows about the user who opened it.
 *
 * <p>The navigator filters the capability list with this record. A user therefore never
 * reads an entry that the key cannot call, that the world system does not carry, or that
 * the user has no authority to run.
 *
 * <p>Two fields are deliberately permissive. An empty scope set and a null system both mean
 * "not known". The filter then keeps the entry. A menu that hides an entry on missing
 * knowledge is worse than a call that fails with a clear message.
 *
 * @param guildId       the Discord guild
 * @param discordUserId the Discord user who clicked. The state cache keys on it
 * @param foundryUserId the Foundry user id of a valid verified link, or null when no link exists
 * @param gm            true when the user has a code link or the pairing link to a Foundry
 *                      user with role 3 or 4
 * @param system        the game system id of the world, for example {@code dnd5e}, or null
 * @param scopes        the scopes that the relay key grants, or an empty set when not known
 * @param serverAdmin   true when the user holds the Discord Manage Server permission
 */
public record MenuContext(
        String guildId,
        String discordUserId,
        String foundryUserId,
        boolean gm,
        String system,
        Set<String> scopes,
        boolean serverAdmin) {

    public MenuContext {
        scopes = scopes == null ? Set.of() : Set.copyOf(scopes);
        system = blankToNull(system);
        foundryUserId = blankToNull(foundryUserId);
    }

    /** A context for a user with no Manage Server permission. */
    public MenuContext(String guildId, String discordUserId, String foundryUserId, boolean gm,
                       String system, Set<String> scopes) {
        this(guildId, discordUserId, foundryUserId, gm, system, scopes, false);
    }

    /** A context for a player with no known scopes and no known system. */
    public static MenuContext of(String guildId, String discordUserId, String foundryUserId, boolean gm) {
        return new MenuContext(guildId, discordUserId, foundryUserId, gm, null, Set.of());
    }

    /** True when the relay key grants the scope, or when the scope set is not known. */
    public boolean hasScope(String scope) {
        if (scope == null || scope.isBlank() || scopes.isEmpty()) {
            return true;
        }
        return scopes.contains(scope);
    }

    /**
     * True when the user holds enough authority for the access level.
     *
     * <p>A bot setting needs Manage Server alone. Every other level needs a verified link,
     * and a GM level needs a code link or the pairing link to a Foundry GM user.
     */
    public boolean allows(AccessLevel access) {
        if (access == AccessLevel.ADMIN) {
            return serverAdmin;
        }
        if (foundryUserId == null) {
            return false;
        }
        return access == null || access == AccessLevel.PLAYER || gm;
    }

    /** True when the world runs the system that the entry needs, or when the system is not known. */
    public boolean supports(String required) {
        if (required == null || required.isBlank() || system == null) {
            return true;
        }
        return system.equalsIgnoreCase(required);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
