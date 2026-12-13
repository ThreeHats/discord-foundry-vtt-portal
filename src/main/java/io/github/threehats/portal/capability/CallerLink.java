package io.github.threehats.portal.capability;

import java.util.Objects;

/**
 * The verified link of the user who started a call, with the current Foundry role.
 *
 * <p>Every call carries {@link #foundryUserId} as its {@code userId}, and the Foundry module
 * gives a user with role 3 or 4 GM authority. Thus a link that a GM made counts only while
 * its Foundry user has role 1 or 2. A link to a GM user needs the code, or the one pairing link.
 *
 * @param foundryUserId the Foundry user {@code _id}
 * @param role          the current Foundry role, from 0 to 4
 * @param codeLink      true when the user proved the link with a code or at pairing, false
 *                      for a GM link
 * @param roleKnown     false for a link whose current role the bot cannot read now, when the
 *                      link has no last known role that counts. Until a read succeeds, such a
 *                      code link gives the player level, and such a GM link gives no access
 */
public record CallerLink(String foundryUserId, int role, boolean codeLink, boolean roleKnown) {

    /** The lowest Foundry role with GM authority: the Assistant GM. */
    public static final int ASSISTANT_GM = 3;

    public CallerLink {
        Objects.requireNonNull(foundryUserId, "foundryUserId");
    }

    /** The name of a Foundry user role, or null for an unknown one. */
    public static String roleName(int role) {
        return switch (role) {
            case 1 -> "Player";
            case 2 -> "Trusted Player";
            case 3 -> "Assistant GM";
            case 4 -> "Game Master";
            default -> null;
        };
    }

    /** A link that the user proved with a code or at pairing. */
    public static CallerLink code(String foundryUserId, int role) {
        return new CallerLink(foundryUserId, role, true, true);
    }

    /** A link that a GM made. */
    public static CallerLink byGm(String foundryUserId, int role) {
        return new CallerLink(foundryUserId, role, false, true);
    }

    /**
     * A link whose current role the bot cannot read now, with no last known role that counts.
     *
     * @param codeLink true when the user proved the link with a code or at pairing
     */
    public static CallerLink roleUnknown(String foundryUserId, boolean codeLink) {
        return new CallerLink(foundryUserId, 0, codeLink, false);
    }

    /**
     * False for a GM link whose role is unknown, or whose Foundry user now has GM authority.
     *
     * <p>A code link is always valid. The user proved it, each call carries the
     * {@code userId}, and the module applies the real role. With an unknown role, the bot gives
     * such a link only the player level.
     */
    public boolean valid() {
        return codeLink || (roleKnown && role < ASSISTANT_GM);
    }

    /** GM for a code link to a role 3 or 4 user, else PLAYER. */
    public AccessLevel access() {
        return roleKnown && codeLink && role >= ASSISTANT_GM ? AccessLevel.GM : AccessLevel.PLAYER;
    }
}
