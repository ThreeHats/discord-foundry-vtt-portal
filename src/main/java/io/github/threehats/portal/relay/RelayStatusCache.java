package io.github.threehats.portal.relay;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.OptionalInt;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Keeps the upload limit of each relay, from {@code maxUploadSizeMB} of {@code GET /api/status}.
 *
 * <p>The bot reads the status once an hour for each relay URL. A 413 from the relay means that
 * the limit can have changed, thus the caller then calls {@link #forget} and the next upload
 * reads the status again.
 */
@ApplicationScoped
public class RelayStatusCache {

    /** How long a status read stays valid. */
    static final Duration TTL = Duration.ofHours(1);

    @Inject
    FoundryRelayClient relay;

    Clock clock = Clock.systemUTC();

    private final Map<String, Entry> entries = new ConcurrentHashMap<>();

    private record Entry(OptionalInt maxUploadSizeMB, Instant readAt) {}

    public RelayStatusCache() {
    }

    /** Builds a cache around a client, for a test that needs no container. */
    RelayStatusCache(FoundryRelayClient relay, Clock clock) {
        this.relay = relay;
        this.clock = clock;
    }

    /**
     * The upload limit of the relay in MB.
     *
     * @return empty when the relay status has no {@code maxUploadSizeMB}, which is a relay
     *         before 4.0.0
     * @throws RelayException when the bot cannot read the status
     */
    public OptionalInt maxUploadSizeMB(String relayUrl) {
        Instant now = clock.instant();
        Entry cached = entries.get(relayUrl);
        if (cached != null && cached.readAt().plus(TTL).isAfter(now)) {
            return cached.maxUploadSizeMB();
        }
        JsonNode node = relay.getStatus(relayUrl).path("maxUploadSizeMB");
        OptionalInt limit = node.isIntegralNumber() && node.asInt() > 0
                ? OptionalInt.of(node.asInt()) : OptionalInt.empty();
        entries.put(relayUrl, new Entry(limit, now));
        return limit;
    }

    /** Drops the stored status of a relay, so the next read asks the relay again. */
    public void forget(String relayUrl) {
        if (relayUrl != null) {
            entries.remove(relayUrl);
        }
    }
}
