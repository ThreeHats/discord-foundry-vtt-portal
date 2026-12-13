package io.github.threehats.portal.menu.feed;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The query string of a relay read.
 *
 * <p>Every read carries the Foundry user id of the person who opened the menu. The Foundry
 * module runs in a browser that holds GM authority, and {@code userId} is the claim that
 * lowers that authority. The module wraps its permission checks in {@code if (user) { ... }},
 * so a read without the claim returns every document in the world. A picker must show the
 * documents of the user, and no more. See {@code docs/OVERLAY-SCHEMA.md}.
 */
public final class RelayQuery {

    /** The name of the claim that lowers the authority of a call. */
    public static final String USER_ID = "userId";

    private RelayQuery() {}

    /** A query string that carries the user claim, and nothing else. */
    public static Map<String, String> forUser(String foundryUserId) {
        return with(foundryUserId, new LinkedHashMap<>());
    }

    /** A query string that carries the user claim and one more pair. */
    public static Map<String, String> forUser(String foundryUserId, String name, String value) {
        Map<String, String> query = new LinkedHashMap<>();
        query.put(name, value);
        return with(foundryUserId, query);
    }

    private static Map<String, String> with(String foundryUserId, Map<String, String> query) {
        if (foundryUserId != null && !foundryUserId.isBlank()) {
            query.put(USER_ID, foundryUserId.trim());
        }
        return query;
    }
}
