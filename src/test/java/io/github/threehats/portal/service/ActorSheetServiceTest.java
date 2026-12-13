package io.github.threehats.portal.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.bot.DiscordBotService;
import io.github.threehats.portal.persistence.ActorDiscordMessage;
import io.github.threehats.portal.persistence.ActorMessageRepository;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.persistence.UserMapping;
import io.github.threehats.portal.relay.FoundryDnd5eClient;
import io.vertx.core.Future;
import io.vertx.core.Handler;
import io.vertx.core.Vertx;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.channel.concrete.NewsChannel;
import net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel;
import net.dv8tion.jda.api.exceptions.ErrorResponseException;
import net.dv8tion.jda.api.requests.ErrorResponse;
import net.dv8tion.jda.api.requests.restaction.MessageCreateAction;
import net.dv8tion.jda.api.requests.restaction.MessageEditAction;
import net.dv8tion.jda.api.utils.messages.MessageCreateData;
import net.dv8tion.jda.api.utils.messages.MessageEditData;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Proves that the live sheet of an actor comes back after its message is gone, and stays single. */
class ActorSheetServiceTest {

    private static final String ACTOR = "Actor.aaaaaaaaaaaaaaaa";

    private final GuildConfig guild = new GuildConfig();
    private final AtomicReference<String> storedId = new AtomicReference<>();
    private final AtomicInteger sent = new AtomicInteger();
    private ActorMessageRepository messages;
    private NewsChannel channel;
    private MessageCreateAction send;
    private FoundryDnd5eClient dnd5e;
    private ActiveActorService active;
    private GuildConfigRepository guilds;
    private ActorSheetService service;

    @BeforeEach
    void setUp() throws Exception {
        guild.guildId = "g1";
        guild.clientId = "c1";
        guild.actorChannelId = "100";

        // The table, as one cell.
        messages = mock(ActorMessageRepository.class);
        when(messages.findByGuildAndActor("g1", ACTOR)).thenAnswer(call -> {
            String id = storedId.get();
            if (id == null) return Optional.empty();
            ActorDiscordMessage row = new ActorDiscordMessage();
            row.messageId = id;
            return Optional.of(row);
        });
        doAnswer(call -> {
            storedId.set(call.getArgument(2));
            return null;
        }).when(messages).upsertMessageId(eq("g1"), eq(ACTOR), anyString());

        // An announcement channel: the sheet post takes each channel kind that the select offers.
        channel = mock(NewsChannel.class);
        send = mock(MessageCreateAction.class);
        when(channel.sendMessage(any(MessageCreateData.class))).thenReturn(send);
        when(send.complete()).thenAnswer(call -> {
            Message message = mock(Message.class);
            when(message.getId()).thenReturn("new-" + sent.incrementAndGet());
            return message;
        });

        JDA jda = mock(JDA.class);
        when(jda.getChannelById(GuildMessageChannel.class, "100")).thenReturn(channel);
        DiscordBotService bot = mock(DiscordBotService.class);
        when(bot.getJda()).thenReturn(jda);

        guilds = mock(GuildConfigRepository.class);
        when(guilds.findById("g1")).thenReturn(guild);

        UserMapping link = new UserMapping();
        link.foundryUserId = "f1";
        active = mock(ActiveActorService.class);
        when(active.playerOf(guild, ACTOR)).thenReturn(Optional.of(link));

        dnd5e = mock(FoundryDnd5eClient.class);
        when(dnd5e.getActorDetails(guild, ACTOR, "f1")).thenReturn(new ObjectMapper().readTree(
            "{\"data\": {\"stats\": {\"name\": \"Vala\", \"hp\": {\"value\": 5, \"max\": 9}}}}"));

        service = new ActorSheetService();
        service.guildConfigRepo = guilds;
        service.actorMessageRepo = messages;
        service.dnd5eClient = dnd5e;
        service.botService = bot;
        service.activeActors = active;
    }

    private MessageEditAction editThatThrows(String messageId, ErrorResponse response) {
        ErrorResponseException error = mock(ErrorResponseException.class);
        when(error.getErrorResponse()).thenReturn(response);
        MessageEditAction edit = mock(MessageEditAction.class);
        when(edit.complete()).thenThrow(error);
        when(channel.editMessageById(eq(messageId), any(MessageEditData.class))).thenReturn(edit);
        return edit;
    }

    @Test
    @DisplayName("the timer of an actor leaves no entry after it fires")
    @SuppressWarnings("unchecked")
    void aFiredTimerLeavesNoEntry() {
        Vertx vertx = mock(Vertx.class);
        AtomicReference<Handler<Long>> timer = new AtomicReference<>();
        when(vertx.setTimer(eq(400L), any())).thenAnswer(call -> {
            timer.set(call.getArgument(1));
            return 7L;
        });
        when(vertx.executeBlocking(any(Callable.class), eq(false))).thenReturn(Future.succeededFuture());
        service.vertx = vertx;

        service.scheduleUpdate(guild, ACTOR);
        assertEquals(1, service.pendingTimers.size());
        timer.get().handle(7L);

        assertEquals(0, service.pendingTimers.size());
    }

    @Test
    @DisplayName("a deleted sheet message gets a new message, and the table holds the new id")
    void unknownMessageIsReplaced() {
        storedId.set("old");
        editThatThrows("old", ErrorResponse.UNKNOWN_MESSAGE);

        service.update(guild, ACTOR);

        assertEquals(1, sent.get());
        assertEquals("new-1", storedId.get());
    }

    @Test
    @DisplayName("a different edit failure sends no second message")
    void otherFailureKeepsTheMessage() {
        storedId.set("old");
        editThatThrows("old", ErrorResponse.MISSING_PERMISSIONS);

        service.update(guild, ACTOR);

        verify(channel, never()).sendMessage(any(MessageCreateData.class));
        assertEquals("old", storedId.get());
    }

    @Test
    @DisplayName("a good edit sends no message")
    void editKeepsTheMessage() {
        storedId.set("old");
        MessageEditAction edit = mock(MessageEditAction.class);
        when(channel.editMessageById(eq("old"), any(MessageEditData.class))).thenReturn(edit);

        service.update(guild, ACTOR);

        verify(edit).complete();
        verify(channel, never()).sendMessage(any(MessageCreateData.class));
    }

    @Test
    @DisplayName("a send that fails does not stop the update, and stores no id")
    void failedSendIsCaught() {
        doThrow(new IllegalStateException("no permission")).when(send).complete();

        service.update(guild, ACTOR);

        assertEquals(null, storedId.get());
    }

    @Test
    @DisplayName("two updates of a new actor at the same time send one message")
    void twoUpdatesSendOneMessage() throws Exception {
        MessageEditAction edit = mock(MessageEditAction.class);
        when(channel.editMessageById(anyString(), any(MessageEditData.class))).thenReturn(edit);
        // The send is slow, as a call to Discord is. The second update starts in that time.
        CountDownLatch firstSendStarted = new CountDownLatch(1);
        doAnswer(call -> {
            firstSendStarted.countDown();
            Thread.sleep(300);
            Message message = mock(Message.class);
            when(message.getId()).thenReturn("new-" + sent.incrementAndGet());
            return message;
        }).when(send).complete();

        Thread first = new Thread(() -> service.update(guild, ACTOR));
        Thread second = new Thread(() -> service.update(guild, ACTOR));
        first.start();
        firstSendStarted.await(5, TimeUnit.SECONDS);
        second.start();
        first.join(5000);
        second.join(5000);

        assertEquals(1, sent.get());
        verify(edit).complete();
    }

    /** Makes the sheet read of the actor wait for the latch, and counts the reads. */
    private AtomicInteger slowRead(CountDownLatch started, CountDownLatch release) throws Exception {
        AtomicInteger reads = new AtomicInteger();
        when(dnd5e.getActorDetails(guild, ACTOR, "f1")).thenAnswer(call -> {
            reads.incrementAndGet();
            started.countDown();
            release.await(5, TimeUnit.SECONDS);
            return new ObjectMapper().readTree("{\"data\": {\"stats\": {\"name\": \"Vala\"}}}");
        });
        return reads;
    }

    @Test
    @DisplayName("events during an update of an actor do not wait, and cause one more update")
    void eventsDuringAnUpdateCauseOneMoreUpdate() throws Exception {
        MessageEditAction edit = mock(MessageEditAction.class);
        when(channel.editMessageById(anyString(), any(MessageEditData.class))).thenReturn(edit);
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger reads = slowRead(started, release);
        Thread first = new Thread(() -> service.update(guild, ACTOR));
        first.start();
        assertTrue(started.await(5, TimeUnit.SECONDS));

        // The thread of each event is free at once, while the relay read of the first one waits.
        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> {
            for (int i = 0; i < 19; i++) service.update(guild, ACTOR);
        });
        release.countDown();
        first.join(5000);

        assertEquals(2, reads.get());
        assertEquals(1, sent.get());
        verify(edit, times(1)).complete();
        assertEquals(0, service.inFlight.size());
    }

    @Test
    @DisplayName("a slow relay read of one actor does not delay an actor of a different guild")
    void aSlowActorDoesNotDelayADifferentGuild() throws Exception {
        // The second actor has the same hash bucket of 64 as the first one.
        int bucket = Math.floorMod(("g1:" + ACTOR).hashCode(), 64);
        String other = null;
        for (int i = 0; other == null; i++) {
            String candidate = "Actor.b" + i;
            if (Math.floorMod(("g2:" + candidate).hashCode(), 64) == bucket) other = candidate;
        }
        String otherActor = other;
        GuildConfig second = new GuildConfig();
        second.guildId = "g2";
        second.clientId = "c2";
        second.actorChannelId = "100";
        when(guilds.findById("g2")).thenReturn(second);
        UserMapping link = new UserMapping();
        link.foundryUserId = "f2";
        when(active.playerOf(second, otherActor)).thenReturn(Optional.of(link));
        when(messages.findByGuildAndActor("g2", otherActor)).thenReturn(Optional.empty());
        when(dnd5e.getActorDetails(second, otherActor, "f2")).thenReturn(new ObjectMapper().readTree("{}"));
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        slowRead(started, release);
        Thread first = new Thread(() -> service.update(guild, ACTOR));
        first.start();
        assertTrue(started.await(5, TimeUnit.SECONDS));

        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> service.update(second, otherActor));

        verify(messages).upsertMessageId("g2", otherActor, "new-1");
        release.countDown();
        first.join(5000);
    }

    @Test
    @DisplayName("an update that throws leaves the actor free for the next update")
    void aFailedUpdateLeavesTheActorFree() {
        when(guilds.findById("g1")).thenThrow(new IllegalStateException("no connection")).thenReturn(guild);
        try {
            service.update(guild, ACTOR);
        } catch (IllegalStateException expected) {
            // The caller writes the failure to the log.
        }

        service.update(guild, ACTOR);

        assertEquals(1, sent.get());
    }

    @Test
    @DisplayName("an event that arrives during an update that throws gets an update from the timer")
    void anEventDuringAnUpdateThatThrowsGetsAnUpdate() {
        io.vertx.core.Vertx vertx = mock(io.vertx.core.Vertx.class);
        service.vertx = vertx;
        when(guilds.findById("g1")).thenAnswer(call -> {
            // The second event arrives while the first update runs.
            service.update(guild, ACTOR);
            throw new IllegalStateException("no connection");
        });

        assertThrows(IllegalStateException.class, () -> service.update(guild, ACTOR));

        assertTrue(service.inFlight.isEmpty());
        verify(vertx).setTimer(eq(400L), any());

        // An update that throws with no event in flight starts no timer.
        doThrow(new IllegalStateException("no connection")).when(guilds).findById("g1");
        assertThrows(IllegalStateException.class, () -> service.update(guild, ACTOR));
        verify(vertx, times(1)).setTimer(eq(400L), any());
    }

    @Test
    @DisplayName("the part of an update that has a transaction reads no sheet and calls Discord not at all")
    void theTransactionHoldsNoRelayReadAndNoDiscordCall() throws Exception {
        storedId.set("old");

        ActorSheetService.Target target = service.target(guild, ACTOR, "f1");

        assertEquals(new ActorSheetService.Target("100", "f1", "old"), target);
        // The search for the player can read the actor from the relay.
        verifyNoInteractions(dnd5e, channel, active);
        List<String> transactional = new ArrayList<>();
        for (java.lang.reflect.Method method : ActorSheetService.class.getDeclaredMethods()) {
            if (method.isAnnotationPresent(jakarta.transaction.Transactional.class)) {
                transactional.add(method.getName());
            }
        }
        assertEquals(List.of("target"), transactional);
    }
}
