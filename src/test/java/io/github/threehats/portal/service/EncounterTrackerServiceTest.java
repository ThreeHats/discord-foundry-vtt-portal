package io.github.threehats.portal.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.bot.DiscordBotService;
import io.github.threehats.portal.format.Glyphs;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;
import net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel;
import net.dv8tion.jda.api.exceptions.ErrorResponseException;
import net.dv8tion.jda.api.requests.ErrorResponse;
import net.dv8tion.jda.api.requests.restaction.MessageCreateAction;
import net.dv8tion.jda.api.requests.restaction.MessageEditAction;
import net.dv8tion.jda.api.utils.messages.MessageCreateData;
import net.dv8tion.jda.api.utils.messages.MessageEditData;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import java.util.function.Consumer;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Proves that the encounter channel shows the public view of a combat event. */
class EncounterTrackerServiceTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** A combat event of the module: the GM view. */
    private static final String EVENT = """
        {"encounterId": "enc1", "round": 2, "turn": %d, "combatants": [
          {"id": "a", "name": "Secret Assassin", "initiative": 20, "hidden": true, "playerOwned": false,
           "hp": {"value": 40, "max": 52}},
          {"id": "b", "name": "Lia", "initiative": 15, "hidden": false, "playerOwned": true,
           "hp": {"value": 20, "max": 24}},
          {"id": "c", "name": "Goblin", "initiative": 10, "hidden": false, "playerOwned": false,
           "hp": {"value": 5, "max": 7}}]}
        """;

    private final GuildConfig guild = new GuildConfig();
    private EncounterTrackerService tracker;
    private TextChannel channel;

    @BeforeEach
    void setUp() {
        guild.guildId = "900";
        guild.encounterChannelId = "700";
        guild.encounterMessageId = "800";
        channel = mock(TextChannel.class);
        JDA jda = mock(JDA.class);
        when(jda.getChannelById(GuildMessageChannel.class, "700")).thenReturn(channel);
        when(channel.sendMessageEmbeds(any(MessageEmbed.class))).thenReturn(mock(MessageCreateAction.class));
        when(channel.editMessageById(eq("800"), any(MessageEditData.class))).thenReturn(mock(MessageEditAction.class));

        tracker = new EncounterTrackerService();
        tracker.botService = mock(DiscordBotService.class);
        when(tracker.botService.getJda()).thenReturn(jda);
        tracker.guildConfigRepo = mock(GuildConfigRepository.class);
        when(tracker.guildConfigRepo.findById("900")).thenReturn(guild);
        when(tracker.guildConfigRepo.inTransaction(any())).thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());
    }

    /** One entry of the encounter list of the relay, in the GM view. */
    private static JsonNode listEntry(String id) throws Exception {
        return MAPPER.readTree("""
            {"id": "%s", "round": 3, "turn": 1, "current": true, "currentCombatantId": "b", "combatants": [
              {"id": "a", "name": "Secret Assassin", "initiative": 20, "hidden": true, "hp": {"value": 40, "max": 52}},
              {"id": "b", "name": "Lia", "initiative": 15, "hidden": false, "hp": {"value": 20, "max": 24}},
              {"id": "c", "name": "Goblin", "initiative": 10, "hidden": false, "hp": {"value": 5, "max": 7}}]}
            """.formatted(id));
    }

    private static JsonNode event(int turn) throws Exception {
        return MAPPER.readTree(EVENT.formatted(turn));
    }

    private static void assertPublic(String roster) {
        assertTrue(roster.contains("Lia") && roster.contains("Goblin"), roster);
        assertFalse(roster.contains("Assassin"), roster);
        assertTrue(roster.contains("20/24"), roster);
        assertFalse(roster.contains("5/7") || roster.contains("40/52"), roster);
    }

    @Test
    void theStartPostHasNoHiddenCombatantAndNoMonsterHitPoints() throws Exception {
        tracker.onEncounterStart(guild, event(1));

        ArgumentCaptor<MessageEmbed> post = ArgumentCaptor.forClass(MessageEmbed.class);
        verify(channel).sendMessageEmbeds(post.capture());
        assertPublic(post.getValue().getDescription());
    }

    @Test
    void theTurnEditHasNoHiddenCombatantAndNoMonsterHitPoints() throws Exception {
        tracker.updateEncounterEmbed(guild, event(2), null);

        String roster = edit().getEmbeds().get(0).getDescription();
        assertPublic(roster);
        assertTrue(roster.split("\n")[1].startsWith(Glyphs.TURN_CURRENT), roster);
    }

    @Test
    void theTurnOfAHiddenCombatantPutsTheMarkOnNoRow() throws Exception {
        tracker.updateEncounterEmbed(guild, event(0), null);

        String roster = edit().getEmbeds().get(0).getDescription();
        assertPublic(roster);
        assertFalse(roster.contains(Glyphs.TURN_CURRENT), roster);
    }

    @SuppressWarnings("unchecked")
    private void theEditFailsWith(Throwable error) {
        MessageEditAction edit = mock(MessageEditAction.class);
        doAnswer(inv -> {
            ((Consumer<Throwable>) inv.getArgument(1)).accept(error);
            return null;
        }).when(edit).queue(any(), any());
        when(channel.editMessageById(eq("800"), any(MessageEditData.class))).thenReturn(edit);
    }

    private static ErrorResponseException discordError(ErrorResponse response) {
        ErrorResponseException error = mock(ErrorResponseException.class);
        when(error.getErrorResponse()).thenReturn(response);
        return error;
    }

    @Test
    @SuppressWarnings("unchecked")
    void aDeletedTrackerMessageIsPostedAgain() throws Exception {
        theEditFailsWith(discordError(ErrorResponse.UNKNOWN_MESSAGE));
        MessageCreateAction post = mock(MessageCreateAction.class);
        when(channel.sendMessage(any(MessageCreateData.class))).thenReturn(post);
        Message posted = mock(Message.class);
        when(posted.getId()).thenReturn("801");
        doAnswer(inv -> {
            ((Consumer<Message>) inv.getArgument(0)).accept(posted);
            return null;
        }).when(post).queue(any(), any());

        tracker.updateEncounterEmbed(guild, event(2), null);

        ArgumentCaptor<MessageCreateData> again = ArgumentCaptor.forClass(MessageCreateData.class);
        verify(channel).sendMessage(again.capture());
        assertPublic(again.getValue().getEmbeds().get(0).getDescription());
        InOrder order = inOrder(tracker.guildConfigRepo);
        order.verify(tracker.guildConfigRepo).clearEncounterMessageId("900");
        order.verify(tracker.guildConfigRepo).saveEncounterMessageId("900", "801");
    }

    @Test
    void anEditThatFailsForADifferentCausePostsNothing() throws Exception {
        theEditFailsWith(discordError(ErrorResponse.MISSING_PERMISSIONS));

        tracker.updateEncounterEmbed(guild, event(2), null);

        verify(channel, never()).sendMessage(any(MessageCreateData.class));
        verify(tracker.guildConfigRepo, never()).clearEncounterMessageId("900");
    }

    /** The end of the last encounter can be missing, and then its message id is still stored. */
    @Test
    void aNewEncounterForgetsTheOldMessageBeforeItPosts() throws Exception {
        guild.encounterId = "enc0";

        tracker.onEncounterStart(guild, event(1));

        InOrder order = inOrder(tracker.guildConfigRepo, channel);
        order.verify(tracker.guildConfigRepo).inTransaction(any());
        order.verify(channel).sendMessageEmbeds(any(MessageEmbed.class));
        assertNull(guild.encounterMessageId);
        assertEquals("enc1", guild.encounterId);
    }

    /** A bot that starts in the middle of an encounter gets no start event for it. */
    @Test
    void aStreamThatOpensInTheMiddleOfAnEncounterPostsOneTracker() throws Exception {
        guild.encounterMessageId = null;
        theChannelPosts("801");

        tracker.onStreamOpen(guild, listEntry("enc1"));

        ArgumentCaptor<MessageEmbed> post = ArgumentCaptor.forClass(MessageEmbed.class);
        verify(channel).sendMessageEmbeds(post.capture());
        assertEquals("Encounter — Round 3", post.getValue().getTitle());
        String roster = post.getValue().getDescription();
        assertTrue(roster.contains("Lia") && roster.contains("Goblin"), roster);
        assertFalse(roster.contains("Assassin") || roster.contains("5/7"), roster);
        assertEquals("enc1", guild.encounterId);
        verify(tracker.guildConfigRepo).saveEncounterMessageId("900", "801");
        // A post of only embeds has no content, thus it pings no member.
        verify(channel, never()).sendMessage(any(MessageCreateData.class));
    }

    /** A relay that starts again opens each stream again in some seconds. */
    @Test
    void aStreamThatOpensAgainPostsNothingForAnEncounterWithAMessage() throws Exception {
        guild.encounterId = "enc1";

        tracker.onStreamOpen(guild, listEntry("enc1"));
        tracker.onStreamOpen(guild, listEntry("enc1"));

        verify(channel, never()).sendMessageEmbeds(any(MessageEmbed.class));
        verify(channel, never()).sendMessage(any(MessageCreateData.class));
        verify(channel, never()).editMessageById(any(String.class), any(MessageEditData.class));
        assertEquals("800", guild.encounterMessageId);
    }

    /** The bot can miss the end of one encounter and the start of the next one. */
    @Test
    void aStreamThatOpensPostsATrackerWhenTheStoredMessageIsOfADifferentEncounter() throws Exception {
        guild.encounterId = "enc0";

        tracker.onStreamOpen(guild, listEntry("enc1"));

        verify(channel).sendMessageEmbeds(any(MessageEmbed.class));
        assertNull(guild.encounterMessageId);
        assertEquals("enc1", guild.encounterId);
    }

    /** The stream can open a moment before the start, and then the read sees the new encounter. */
    @Test
    void theStartEventOfAnEncounterThatTheOpenStreamPostedPostsNothing() throws Exception {
        guild.encounterMessageId = null;

        tracker.onStreamOpen(guild, listEntry("enc1"));
        tracker.onEncounterStart(guild, event(1));

        verify(channel).sendMessageEmbeds(any(MessageEmbed.class));
    }

    @Test
    void theEndForgetsTheEncounter() {
        guild.encounterId = "enc1";

        tracker.onEncounterEnd(guild, 2);

        assertNull(guild.encounterId);
        verify(tracker.guildConfigRepo).clearEncounterMessageId("900");
    }

    @SuppressWarnings("unchecked")
    private void theChannelPosts(String messageId) {
        MessageCreateAction post = mock(MessageCreateAction.class);
        when(channel.sendMessageEmbeds(any(MessageEmbed.class))).thenReturn(post);
        Message posted = mock(Message.class);
        when(posted.getId()).thenReturn(messageId);
        doAnswer(inv -> {
            ((Consumer<Message>) inv.getArgument(0)).accept(posted);
            return null;
        }).when(post).queue(any(), any());
    }

    /**
     * A transaction around the start would write the cleared id at its commit, after the post
     * went out. That write could then replace the id of the new message.
     */
    @Test
    void theStartClearsTheOldIdInATransactionOfItsOwn() throws Exception {
        java.lang.reflect.Method start = EncounterTrackerService.class.getMethod(
            "onEncounterStart", GuildConfig.class, JsonNode.class);

        assertFalse(start.isAnnotationPresent(jakarta.transaction.Transactional.class));
        assertFalse(EncounterTrackerService.class.isAnnotationPresent(jakarta.transaction.Transactional.class));
        assertTrue(GuildConfigRepository.class.getMethod("inTransaction", Supplier.class)
            .isAnnotationPresent(jakarta.transaction.Transactional.class));
    }

    private MessageEditData edit() {
        ArgumentCaptor<MessageEditData> edit = ArgumentCaptor.forClass(MessageEditData.class);
        verify(channel).editMessageById(eq("800"), edit.capture());
        return edit.getValue();
    }
}
