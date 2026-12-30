package io.github.threehats.portal.interaction;

public interface BotGuild {
    /** The Portal settings key for this interaction. See {@link WorldScope}. */
    String getId();

    /** Discord snowflake of the message behind this control, if any. */
    default long sourceMessageId() { return 0; }
}
