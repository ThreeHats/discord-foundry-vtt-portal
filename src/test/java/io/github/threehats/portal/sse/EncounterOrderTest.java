package io.github.threehats.portal.sse;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.bot.DiscordBotService;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.service.ActiveActorService;
import io.github.threehats.portal.service.EncounterTrackerService;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;
import net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Proves that the encounter events of one guild run one after the other, in the order of the stream. */
class EncounterOrderTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final List<Runnable> workers = new ArrayList<>();
    private SseSubscriptionManager manager;
    private EncounterTrackerService tracker;

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = SseSubscriptionManager.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    @BeforeEach
    void setUp() throws Exception {
        JDA jda = mock(JDA.class);
        when(jda.getChannelById(eq(GuildMessageChannel.class), any(String.class))).thenReturn(mock(TextChannel.class));
        DiscordBotService bot = mock(DiscordBotService.class);
        when(bot.getJda()).thenReturn(jda);
        tracker = mock(EncounterTrackerService.class);

        manager = new SseSubscriptionManager();
        set(manager, "botService", bot);
        set(manager, "encounterTracker", tracker);
        set(manager, "activeActors", mock(ActiveActorService.class));
        manager.laneExecutor = (Executor) workers::add;
    }

    private static GuildConfig guild(String id) {
        GuildConfig guild = new GuildConfig();
        guild.guildId = id;
        guild.encounterChannelId = "700";
        return guild;
    }

    private void encounterEvent(GuildConfig guild, String type, String json) throws Exception {
        Method handle = SseSubscriptionManager.class.getDeclaredMethod(
            "handleEncounterEvent", GuildConfig.class, String.class, JsonNode.class);
        handle.setAccessible(true);
        handle.invoke(manager, guild, type, MAPPER.readTree(json));
    }

    @Test
    void theEventsOfOneGuildShareOneWorkerAndKeepTheirOrder() throws Exception {
        GuildConfig guild = guild("900");
        JsonNode first = MAPPER.readTree("{\"round\":1,\"turn\":0}");
        JsonNode second = MAPPER.readTree("{\"round\":1,\"turn\":1}");

        encounterEvent(guild, "combat-turn", first.toString());
        encounterEvent(guild, "combat-turn", second.toString());
        encounterEvent(guild, "combat-end", "{\"round\":1}");

        // Two workers for one guild could finish in any order, and the older roster could win.
        assertEquals(1, workers.size());
        workers.get(0).run();
        InOrder order = inOrder(tracker);
        order.verify(tracker).updateEncounterEmbed(eq(guild), eq(first), any());
        order.verify(tracker).updateEncounterEmbed(eq(guild), eq(second), any());
        order.verify(tracker).onEncounterEnd(guild, 1);
    }

    /** The end of a burst tells the state of the world, thus a full lane must not lose it. */
    @Test
    void aFullLaneKeepsTheStartTheNewestTurnAndTheEnd() throws Exception {
        GuildConfig guild = guild("900");
        encounterEvent(guild, "combat-start", "{\"round\":1}");
        for (int turn = 0; turn < 60; turn++) {
            encounterEvent(guild, "combat-turn", "{\"round\":1,\"turn\":" + turn + "}");
        }
        encounterEvent(guild, "combat-end", "{\"round\":1}");

        workers.get(0).run();
        InOrder order = inOrder(tracker);
        order.verify(tracker).onEncounterStart(eq(guild), any());
        order.verify(tracker).updateEncounterEmbed(eq(guild), eq(MAPPER.readTree("{\"round\":1,\"turn\":59}")), any());
        order.verify(tracker).onEncounterEnd(guild, 1);
        verify(tracker, never()).updateEncounterEmbed(eq(guild), eq(MAPPER.readTree("{\"round\":1,\"turn\":0}")), any());
    }

    @Test
    void twoGuildsDoNotWaitForEachOther() throws Exception {
        encounterEvent(guild("900"), "combat-end", "{\"round\":1}");
        encounterEvent(guild("901"), "combat-end", "{\"round\":1}");

        assertEquals(2, workers.size());
    }
}
