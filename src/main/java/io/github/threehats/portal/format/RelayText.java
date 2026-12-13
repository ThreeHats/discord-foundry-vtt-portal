package io.github.threehats.portal.format;

import io.github.threehats.portal.relay.RelayException;

import java.util.UUID;

/**
 * Decides which relay text a reader may see.
 *
 * <p>The relay answers a refusal with {@code {"error": "..."}} and the Foundry module writes
 * that text, for example "User 'Nick' must be a GM to advance encounter turns". That sentence
 * is the most useful thing the bot can show, thus the bot shows it.
 *
 * <p>A failure body is not always a sentence. A proxy in front of the relay answers with an
 * HTML page, and an unhandled module error answers with a stack trace. Neither helps a reader,
 * and a stack trace shows the file layout of the host. This class holds the one test that
 * separates the two, thus every path that writes a relay failure into Discord applies the
 * same rule.
 *
 * <p>Only a {@link RelayException} with an HTTP status and a message from the {@code error}
 * field of a JSON body carries relay text. A plain-text body can come from any host at the
 * relay URL, for example a proxy or a different service. Any other failure, a lost connection
 * included, is a fault of the bot or the network, and its message names hosts, classes or
 * values that a reader must not see. Such a failure gets {@link #GENERIC} and a short error id.
 * The log keeps the stack trace with that id.
 */
public final class RelayText {

    private RelayText() {}

    /** The longest body that still reads as one sentence for a person. */
    private static final int MAX_LENGTH = 300;

    /** The text a reader sees for a failure that has no relay text. */
    public static final String GENERIC = "An unexpected error occurred.";

    /**
     * The reason the relay gave, or {@code null} when the body is not for a reader.
     *
     * @param failure the exception the relay call threw, which may be {@code null}
     */
    public static String reason(Throwable failure) {
        if (!(failure instanceof RelayException relay) || relay.getHttpStatus() <= 0
                || !relay.isRelayText()) return null;
        String message = relay.getMessage();
        if (message == null) return null;
        String text = message.strip();
        // A body that is JSON, HTML or a stack trace is not for a reader.
        if (text.isEmpty() || text.length() > MAX_LENGTH) return null;
        if (text.startsWith("{") || text.startsWith("[") || text.startsWith("<")) return null;
        if (text.contains("\n") || text.contains("\tat ")) return null;
        return text;
    }

    /**
     * The reason the relay gave, or {@code fallback} when the body is not for a reader.
     *
     * <p>Use this where an embed needs a description and cannot show an empty one.
     */
    public static String reasonOr(Throwable failure, String fallback) {
        String reason = reason(failure);
        return reason == null ? fallback : reason;
    }

    /** A short id that ties the message a reader sees to the log line of the failure. */
    public static String newErrorId() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    /**
     * The reason the relay gave, or {@link #GENERIC} with {@code errorId} when the failure
     * has no text for a reader.
     */
    public static String forReader(Throwable failure, String errorId) {
        String reason = reason(failure);
        return reason == null ? GENERIC + " Error ID: `" + errorId + "`." : reason;
    }
}
