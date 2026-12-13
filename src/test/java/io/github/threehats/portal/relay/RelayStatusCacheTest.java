package io.github.threehats.portal.relay;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The bot reads the relay upload limit once an hour, and again after a 413. */
class RelayStatusCacheTest {

    private static final String URL = "https://relay.example";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void theLimitStaysForOneHour() throws Exception {
        FoundryRelayClient relay = mock(FoundryRelayClient.class);
        when(relay.getStatus(URL)).thenReturn(MAPPER.readTree("{\"maxUploadSizeMB\":100}"));
        MutableClock clock = new MutableClock();
        RelayStatusCache cache = new RelayStatusCache(relay, clock);

        assertEquals(OptionalInt.of(100), cache.maxUploadSizeMB(URL));
        clock.now = clock.now.plusSeconds(3599);
        assertEquals(OptionalInt.of(100), cache.maxUploadSizeMB(URL));
        verify(relay, times(1)).getStatus(URL);

        clock.now = clock.now.plusSeconds(2);
        cache.maxUploadSizeMB(URL);
        verify(relay, times(2)).getStatus(URL);
    }

    @Test
    void forgetReadsTheStatusAgain() throws Exception {
        FoundryRelayClient relay = mock(FoundryRelayClient.class);
        when(relay.getStatus(URL)).thenReturn(MAPPER.readTree("{\"maxUploadSizeMB\":500}"));
        RelayStatusCache cache = new RelayStatusCache(relay, new MutableClock());

        cache.maxUploadSizeMB(URL);
        cache.forget(URL);
        cache.maxUploadSizeMB(URL);
        verify(relay, times(2)).getStatus(URL);
    }

    @Test
    void aRelayBeforeVersionFourGivesNoLimit() throws Exception {
        FoundryRelayClient relay = mock(FoundryRelayClient.class);
        when(relay.getStatus(URL)).thenReturn(MAPPER.readTree("{\"status\":\"ok\",\"version\":\"3.4.1\"}"));
        RelayStatusCache cache = new RelayStatusCache(relay, new MutableClock());

        assertEquals(OptionalInt.empty(), cache.maxUploadSizeMB(URL));
    }

    private static final class MutableClock extends Clock {
        Instant now = Instant.parse("2026-10-05T12:00:00Z");

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
