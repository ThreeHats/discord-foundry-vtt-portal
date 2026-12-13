package io.github.threehats.portal.capability;

/**
 * A capability that did not run, with a message the user can read.
 *
 * <p>The executor maps a relay status onto a sentence of its own. The message
 * quotes relay text only for a 400, 403 or 422, and only when
 * {@link io.github.threehats.portal.format.RelayText} accepts that text as a
 * sentence for a reader. Every other relay body stays out of the message.
 *
 * <p>The caller of the executor prints {@link #getMessage()} straight into an
 * error embed, so every message here is written for a player to read.
 */
public class CapabilityException extends RuntimeException {

    /** Why the call did not run. The user interface can branch on this. */
    public enum Kind {
        /** The invoking user has no linked Foundry user. */
        NOT_LINKED,
        /** The guild API key does not hold the scope the relay demands. */
        MISSING_SCOPE,
        /**
         * A value the user gave is not the type the relay wants, or the relay answered 400 or
         * 422. The relay gives each refusal of the Foundry module as a 400, thus a permission
         * refusal of Foundry also has this kind.
         */
        BAD_VALUE,
        /** A value the relay demands did not arrive. */
        MISSING_VALUE,
        /** The engine cannot build this call yet. */
        UNSUPPORTED,
        /** The bot or the relay refused the caller or the key. See {@link #BAD_VALUE} for Foundry. */
        PERMISSION,
        /** The target does not exist, the world is offline, or the world state changed (409). */
        NOT_FOUND,
        /** The relay refused because of its request budget. */
        RATE_LIMITED,
        /** The relay itself failed. */
        RELAY_ERROR,
        /** The bot could not reach the relay at all. */
        UNREACHABLE
    }

    private final Kind kind;

    public CapabilityException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public CapabilityException(Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }

    /** Why the call did not run. */
    public Kind getKind() {
        return kind;
    }

    /** True when another answer from the user fixes the failure. */
    public boolean isUserInput() {
        return kind == Kind.BAD_VALUE || kind == Kind.MISSING_VALUE;
    }

    /** True when a retry of the same call can work. */
    public boolean isRetryable() {
        return kind == Kind.RATE_LIMITED || kind == Kind.RELAY_ERROR || kind == Kind.UNREACHABLE;
    }
}
