package io.github.threehats.portal.relay;

/**
 * A relay call that failed. The HTTP status is 0 for a transport error. The relay text flag is
 * true only when the message is the {@code error} field of a JSON answer. A failure can have a
 * 2xx status: the relay ran the call, and the bot could not use the answer.
 */
public class RelayException extends RuntimeException {

    private final int httpStatus;
    private final boolean relayText;
    private boolean tooLarge;
    private boolean unreadable;
    private boolean keyBound;

    public RelayException(String message) {
        this(message, 0);
    }

    public RelayException(String message, int httpStatus) {
        this(message, httpStatus, false);
    }

    public RelayException(String message, int httpStatus, boolean relayText) {
        super(message);
        this.httpStatus = httpStatus;
        this.relayText = relayText;
    }

    public RelayException(String message, Throwable cause) {
        super(message, cause);
        this.httpStatus = 0;
        this.relayText = false;
    }

    /**
     * An answer that the bot did not read to its end, because it is larger than the limit.
     *
     * @param status the status of the answer, which can be 2xx
     * @param limit  the limit in bytes
     */
    public static RelayException answerTooLarge(int status, long limit) {
        RelayException failure = new RelayException(
            "The relay answer is larger than the limit of " + limit + " bytes", status);
        failure.tooLarge = true;
        return failure;
    }

    /** True when the answer was larger than the limit of the bot. The call can have run. */
    public boolean isAnswerTooLarge() {
        return tooLarge;
    }

    /**
     * A 2xx answer whose body the bot could not read: the body is not JSON, or it stopped
     * before its end.
     *
     * @param status the status of the answer
     */
    public static RelayException unreadableAnswer(int status, Throwable cause) {
        RelayException failure = new RelayException(
            "The relay gave an answer that the bot cannot read: " + cause.getMessage(), status);
        failure.initCause(cause);
        failure.unreadable = true;
        return failure;
    }

    /** True when the relay accepted the call and the bot could not read the body. The call can have run. */
    public boolean isUnreadableAnswer() {
        return unreadable;
    }

    /**
     * A call that the bot did not send, because the key of the guild has a user binding.
     *
     * <p>The status is 403 and the text counts as relay text, thus each caller that shows a
     * relay refusal to its reader shows this text.
     *
     * @param text the text for the reader
     */
    public static RelayException keyBound(String text) {
        RelayException failure = new RelayException(text, 403, true);
        failure.keyBound = true;
        return failure;
    }

    /** True when the bot did not send the call, because the key of the guild has a user binding. */
    public boolean isKeyBound() {
        return keyBound;
    }

    /**
     * True when the relay or the world gave no answer: a transport error, a timeout of the
     * world (408), or a gateway status. A second call at once waits for the same time.
     */
    public boolean isNoAnswer() {
        return httpStatus == 0 || httpStatus == 408
            || httpStatus == 502 || httpStatus == 503 || httpStatus == 504;
    }

    public int getHttpStatus() {
        return httpStatus;
    }

    public boolean isRelayText() {
        return relayText;
    }
}
