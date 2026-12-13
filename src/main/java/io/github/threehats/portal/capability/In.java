package io.github.threehats.portal.capability;

/** Where a capability parameter travels in the HTTP request. */
public enum In {
    /** URL query string, for example {@code ?uuid=...}. */
    QUERY,
    /** A {@code {name}} placeholder inside the path template. */
    PATH,
    /** A property of the JSON request body. */
    BODY,
    /**
     * An HTTP request header. Eight relay operations use these; most are the
     * transport's own {@code x-api-key} or {@code Authorization}, which the
     * relay client supplies, but {@code /session-handshake} takes real inputs
     * this way ({@code x-foundry-url}, {@code x-username}, {@code x-world-name}).
     */
    HEADER
}
