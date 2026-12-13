package io.github.threehats.portal.commands;

import io.github.threehats.portal.interaction.TestBotInteraction;
import io.github.threehats.portal.interaction.TestBotModalInteraction;
import net.dv8tion.jda.api.components.selections.StringSelectMenu;
import io.github.threehats.portal.menu.MenuContext;
import io.github.threehats.portal.menu.Navigator;
import io.github.threehats.portal.persistence.GuildConfig;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.components.label.Label;
import net.dv8tion.jda.api.modals.Modal;
import io.github.threehats.portal.format.Modals;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The landing block of {@code /chat} and the form fallback of its controls. */
class ChatPanelTest {

    private final ChatHub hub = new ChatHub();
    private final GuildConfig guild = new GuildConfig();

    @Test
    @DisplayName("a player gets Send, Whisper and History")
    void playerRow() {
        MenuContext player = new MenuContext("900", "1", "f1", false, "dnd5e", Set.of());

        assertEquals(List.of(List.of("chat:send", "chat:whisper", "chat:history")), rows(hub.block(guild, player)));
    }

    @Test
    @DisplayName("a GM also gets Announce, Export and Clear")
    void gmRows() {
        MenuContext gm = new MenuContext("900", "1", "f1", true, "dnd5e", Set.of());

        assertEquals(List.of(List.of("chat:send", "chat:whisper", "chat:history"),
                List.of("chat:announce", "chat:export", "chat:clear")),
            rows(hub.block(guild, gm)));
    }

    @Test
    @DisplayName("Send leaves a button with its own id when the interaction cannot open a form")
    void sendWithoutModal() {
        TestBotInteraction event = new TestBotInteraction("chat", "1", "900", false, Map.of()) {
            @Override
            public boolean replyModal(Modal modal) {
                return false;
            }
        };

        assertTrue(hub.runLocal(event, ChatHub.SEND));

        assertEquals(Boolean.TRUE, event.getDeferredEphemeral());
        assertEquals(List.of(List.of(ChatHub.SEND)), event.getCapturedComponents().stream()
            .map(row -> row.getButtons().stream().map(Button::getCustomId).toList())
            .toList());
    }

    @Test
    @DisplayName("a user list that is late does not hold the Whisper form: the form asks for a name")
    void whisperWithALateUserList() {
        guild.guildId = "900";
        hub.guilds = mock(GuildConfigRepository.class);
        when(hub.guilds.findByGuildId("900")).thenReturn(Optional.of(guild));
        hub.chat = mock(ChatCommands.class);
        when(hub.chat.whisperTargets(guild)).thenAnswer(call -> {
            Thread.sleep(1500);
            return List.of(Modals.Choice.of("u1", "Bob"));
        });
        hub.firstAnswer = FirstAnswerRead.of(50);
        TestBotInteraction event = new TestBotInteraction("chat", "1", "900", false, Map.of());

        assertTrue(hub.runLocal(event, ChatHub.WHISPER));

        Label to = (Label) event.getCapturedModal().getComponents().get(0);
        assertEquals("To (Foundry username)", to.getLabel());
    }

    @Test
    @DisplayName("the Whisper form lists the users that the world gives in time")
    void whisperWithAUserList() {
        guild.guildId = "900";
        hub.guilds = mock(GuildConfigRepository.class);
        when(hub.guilds.findByGuildId("900")).thenReturn(Optional.of(guild));
        hub.chat = mock(ChatCommands.class);
        when(hub.chat.whisperTargets(guild)).thenReturn(List.of(Modals.Choice.of("u1", "Bob")));
        hub.firstAnswer = FirstAnswerRead.of(2000);
        TestBotInteraction event = new TestBotInteraction("chat", "1", "900", false, Map.of());

        hub.runLocal(event, ChatHub.WHISPER);

        assertEquals("To", ((Label) event.getCapturedModal().getComponents().get(0)).getLabel());
    }

    @Test
    @DisplayName("a world with more users than a select holds also gets a name field")
    void whisperInALargeWorld() {
        guild.guildId = "900";
        hub.guilds = mock(GuildConfigRepository.class);
        when(hub.guilds.findByGuildId("900")).thenReturn(Optional.of(guild));
        hub.chat = mock(ChatCommands.class);
        when(hub.chat.whisperTargets(guild)).thenReturn(IntStream.range(0, 30)
            .mapToObj(i -> Modals.Choice.of("u" + i, "User " + i)).toList());
        hub.firstAnswer = FirstAnswerRead.of(2000);
        TestBotInteraction event = new TestBotInteraction("chat", "1", "900", false, Map.of());

        hub.runLocal(event, ChatHub.WHISPER);

        List<Label> fields = event.getCapturedModal().getComponents().stream().map(Label.class::cast).toList();
        assertEquals(List.of("To (the first 25)", "Or type the Foundry username", "Message"),
            fields.stream().map(Label::getLabel).toList());
        assertEquals(25, ((StringSelectMenu) fields.get(0).getChild()).getOptions().size());
    }

    @Test
    @DisplayName("a typed name of the Whisper form is the reader when the select has no pick")
    void whisperToATypedName() {
        hub.chat = mock(ChatCommands.class);

        hub.handleModal(new TestBotModalInteraction(ChatHub.WHISPER,
            Map.of(ChatHub.TO_NAME_FIELD, "Zed", "message", "Hello"), "1", "900", false));

        verify(hub.chat).whisper(any(), eq("Zed"), eq("Hello"));
    }

    @Test
    @DisplayName("a Whisper form with no pick and no name sends nothing")
    void whisperToNobody() {
        hub.chat = mock(ChatCommands.class);
        TestBotModalInteraction form = new TestBotModalInteraction(ChatHub.WHISPER,
            Map.of("message", "Hello"), "1", "900", false);

        hub.handleModal(form);

        verify(hub.chat, never()).whisper(any(), any(), any());
        assertEquals(ChatHub.NO_TARGET, form.getCapturedEmbeds().get(0).getDescription());
    }

    private static List<List<String>> rows(Navigator.LandingSource.Lead lead) {
        return lead.children().stream().filter(ActionRow.class::isInstance)
            .map(row -> ((ActionRow) row).getButtons().stream().map(Button::getCustomId).toList())
            .toList();
    }
}
