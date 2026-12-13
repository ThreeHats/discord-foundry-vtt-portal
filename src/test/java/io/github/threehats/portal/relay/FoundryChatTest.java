package io.github.threehats.portal.relay;

import io.github.threehats.portal.persistence.GuildConfig;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/** The body of a chat message that the bot sends to Foundry. */
class FoundryChatTest {

    private final GuildConfig guild = new GuildConfig();

    @Test
    @SuppressWarnings("unchecked")
    void aWhisperSendsTheTargetAndNoMessageStyle() {
        FoundryCoreClient core = new FoundryCoreClient();
        core.client = mock(FoundryRelayClient.class);

        core.sendChatMessage(guild, "Meet me at the gate", "u2", null, "u1");

        ArgumentCaptor<Map<String, Object>> body = ArgumentCaptor.forClass(Map.class);
        verify(core.client).post(eq(guild), eq("/chat"), body.capture(), eq(Map.of("userId", "u1")));
        assertEquals("Meet me at the gate", body.getValue().get("content"));
        assertArrayEquals(new String[] {"u2"}, (String[]) body.getValue().get("whisper"));
        // The module copies a number in chatType to the style of the message, and style 3 is
        // the emote style. The whisper list alone makes the message private.
        assertFalse(body.getValue().containsKey("chatType"), "a whisper must not set a message style");
    }
}
