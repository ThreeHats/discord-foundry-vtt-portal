package io.github.threehats.portal.format;

import io.github.threehats.portal.relay.RelayException;
import org.junit.jupiter.api.Test;

import java.net.ConnectException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RelayTextTest {

    private static final String GENERIC = RelayText.GENERIC + " Error ID: `abc12345`.";

    @Test
    void nullPointerGivesGenericText() {
        NullPointerException npe = new NullPointerException(
                "Cannot invoke \"String.length()\" because \"guild.relayUrl\" is null");
        assertEquals(GENERIC, RelayText.forReader(npe, "abc12345"));
        assertNull(RelayText.reason(npe));
    }

    @Test
    void numberFormatGivesGenericText() {
        NumberFormatException nfe = new NumberFormatException("For input string: \"12abc\"");
        assertEquals(GENERIC, RelayText.forReader(nfe, "abc12345"));
    }

    @Test
    void connectErrorGivesGenericText() {
        ConnectException raw = new ConnectException("Failed to connect to relay.internal/10.0.0.4:3010");
        assertEquals(GENERIC, RelayText.forReader(raw, "abc12345"));

        RelayException wrapped = new RelayException("Failed to connect to the relay: " + raw.getMessage(), raw);
        assertEquals(GENERIC, RelayText.forReader(wrapped, "abc12345"));
        assertEquals("Could not reach", RelayText.reasonOr(wrapped, "Could not reach"));
    }

    @Test
    void relayExceptionWithoutStatusGivesGenericText() {
        assertEquals(GENERIC, RelayText.forReader(new RelayException("Invalid relay URL: x"), "abc12345"));
    }

    @Test
    void badRequestGivesRelayText() {
        RelayException refused = new RelayException("User 'Nick' must be a GM to advance encounter turns", 400, true);
        assertEquals("User 'Nick' must be a GM to advance encounter turns",
                RelayText.forReader(refused, "abc12345"));
    }

    @Test
    void relayBodyThatIsNotASentenceGivesGenericText() {
        RelayException dump = new RelayException("{\"stack\":\"TypeError at roll.ts:412\"}", 400, true);
        assertEquals(GENERIC, RelayText.forReader(dump, "abc12345"));
    }

    @Test
    void plainTextBodyGivesGenericText() {
        RelayException banner = new RelayException("Unauthorized", 401);
        assertEquals(GENERIC, RelayText.forReader(banner, "abc12345"));
        assertNull(RelayText.reason(banner));
    }

    @Test
    void errorIdIsShortAndNew() {
        String first = RelayText.newErrorId();
        assertEquals(8, first.length());
        assertTrue(first.matches("[0-9a-f]{8}"));
        assertFalse(first.equals(RelayText.newErrorId()));
    }
}
