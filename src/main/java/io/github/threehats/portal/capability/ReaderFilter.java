package io.github.threehats.portal.capability;

/**
 * What one reader may see in a menu.
 *
 * <p>Four facts hide an entry: the reader has no verified link, the reader lacks
 * the access level, the guild key lacks the scope, or the world runs another game
 * system. The registry applies all four, so a user never reads an action that must
 * fail.
 *
 * @param access      the level the invoking user holds
 * @param scopes      the scopes the guild API key holds
 * @param worldSystem the game system id of the connected world, or null when unknown
 * @param linked      false when the reader has no verified link, which hides every entry
 */
public record ReaderFilter(AccessLevel access, GrantedScopes scopes, String worldSystem, boolean linked) {

    public ReaderFilter {
        access = access == null ? AccessLevel.PLAYER : access;
        scopes = scopes == null ? GrantedScopes.unknown() : scopes;
        worldSystem = worldSystem == null || worldSystem.isBlank() ? null : worldSystem;
    }

    /** A linked reader. */
    public ReaderFilter(AccessLevel access, GrantedScopes scopes, String worldSystem) {
        this(access, scopes, worldSystem, true);
    }

    /** A reader with no GM link. */
    public static ReaderFilter player(GrantedScopes scopes, String worldSystem) {
        return new ReaderFilter(AccessLevel.PLAYER, scopes, worldSystem);
    }

    /** A reader with a code link to a Foundry GM user. */
    public static ReaderFilter gm(GrantedScopes scopes, String worldSystem) {
        return new ReaderFilter(AccessLevel.GM, scopes, worldSystem);
    }

    /** True when this reader sees the entry. */
    public boolean shows(CapabilityEntry entry) {
        return entry != null
                && linked
                && access.permits(entry.access())
                && scopes.grants(entry.scope())
                && entry.overlay().appliesTo(worldSystem);
    }
}
