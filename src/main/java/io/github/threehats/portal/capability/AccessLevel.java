package io.github.threehats.portal.capability;

import java.util.Locale;

/**
 * How much authority a menu action asks for.
 *
 * <p>GM means a code link or the pairing link to a Foundry user with role 3 (Assistant GM) or
 * role 4 (Game Master). A link that a GM made never gives the GM level. The Discord Manage Server permission is not a GM test: it gives only the pairing
 * and the bot settings, thus only {@link #ADMIN} uses it, and no overlay entry declares it.
 */
public enum AccessLevel {

    /** Anyone with a verified link to a Foundry user can run it. */
    PLAYER,
    /** Needs a code link or the pairing link to a Foundry user with role 3 or 4. */
    GM,
    /** Needs the GM level and a confirm step. */
    DESTRUCTIVE,
    /** A bot setting. Needs the Discord Manage Server permission, and no link. */
    ADMIN;

    /**
     * The level of an overlay entry that declares none.
     *
     * <p>GM is the safe default. An entry that forgets to declare its access
     * becomes harder to reach, never easier.
     */
    public static final AccessLevel DEFAULT = GM;

    /** The spelling the overlay file uses, which is the lower-case name. */
    public String jsonName() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** True when the bot must ask the user to confirm before it runs the call. */
    public boolean requiresConfirm() {
        return this == DESTRUCTIVE;
    }

    /**
     * True when a user at this level may run a capability at the given level.
     *
     * <p>A GM sees every entry, the destructive ones included. The confirm step,
     * not a second permission, is what separates a destructive entry from a
     * plain GM entry. A null {@code required} level demands nothing. No link level permits
     * {@link #ADMIN}, which a Discord permission grants.
     */
    public boolean permits(AccessLevel required) {
        return required == null || rank() >= required.rank();
    }

    private int rank() {
        return switch (this) {
            case PLAYER -> 0;
            case GM, DESTRUCTIVE -> 1;
            case ADMIN -> 2;
        };
    }

    /**
     * Maps an overlay {@code access} value onto this enum.
     *
     * @param value the raw text, or null for the default
     * @return the matching level, or {@link #DEFAULT} when the text is absent
     * @throws IllegalArgumentException when the text names no level, or names {@link #ADMIN}
     */
    public static AccessLevel fromJson(String value) {
        if (value == null || value.isBlank()) {
            return DEFAULT;
        }
        String text = value.trim().toLowerCase(Locale.ROOT);
        for (AccessLevel level : values()) {
            if (level != ADMIN && level.jsonName().equals(text)) {
                return level;
            }
        }
        throw new IllegalArgumentException(
                "\"" + value + "\" is not an access level. Use player, gm or destructive");
    }
}
