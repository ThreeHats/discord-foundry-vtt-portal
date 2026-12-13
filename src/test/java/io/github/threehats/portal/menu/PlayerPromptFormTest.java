package io.github.threehats.portal.menu;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.threehats.portal.capability.CapabilityRegistry;
import io.github.threehats.portal.capability.FieldKind;
import io.github.threehats.portal.capability.OverlayLoader;
import io.github.threehats.portal.format.Modals;
import io.github.threehats.portal.menu.feed.ChoiceListSource;
import io.github.threehats.portal.menu.feed.FixedFeeds;
import io.github.threehats.portal.menu.feed.RelayPickerFeeds;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.relay.FoundryRelayClient;
import io.github.threehats.portal.service.ActiveActorService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Proves that the player prompt form collects the question, the players, the options, the visibility and the answer window. */
class PlayerPromptFormTest {

    private static final String ID = "post_players_prompt";

    private static final CapabilityRegistry REGISTRY =
        CapabilityRegistry.of(OverlayLoader.fromClasspath());

    private static MenuContext gm() {
        return new MenuContext("g1", "u1", "f1", true, "dnd5e", Set.of());
    }

    private static FormPlan plan(RelayPickerFeeds feeds) {
        RegistryCatalog catalog = RegistryCatalog.of(REGISTRY, ChoiceListSource.of(null, null), feeds);
        return catalog.plan(catalog.find(ID, gm()).orElseThrow(), gm());
    }

    @Test
    @DisplayName("the question and the players come first, then three optional options, the visibility and the answer window")
    void requiredFieldsFirstThenOptions() {
        FormPlan plan = plan(FixedFeeds.serving(RelayPickerFeeds.PLAYERS,
            List.of(PickerItem.of("user-sam", "Sam"), PickerItem.of("user-alex", "Alex"))));

        assertEquals(List.of("question", "users", "options.1", "options.2", "options.3",
                "timeoutSeconds", "visibility"),
            plan.modalFields().stream().map(ParamField::name).toList());
        assertEquals(FieldKind.MULTI, plan.field("users").kind());
        assertEquals(List.of("user-sam", "user-alex"),
            plan.field("users").choices().stream().map(Modals.Choice::value).toList());
        assertTrue(plan.field("question").required());
        for (int i = 1; i <= 3; i++) {
            ParamField option = plan.field("options." + i);
            assertEquals(FieldKind.TEXT, option.kind());
            assertEquals("Option " + i, option.label());
            assertFalse(option.required());
            assertFalse(option.groupRequired());
        }
        ParamField visibility = plan.field("visibility");
        assertEquals(FieldKind.CHOICE, visibility.kind());
        assertFalse(visibility.required());
        assertEquals(List.of("public", "gm-only"),
            visibility.choices().stream().map(Modals.Choice::value).toList());
        ParamField window = plan.field("timeoutSeconds");
        assertEquals("Answer window", window.label());
        assertFalse(window.required());
        assertEquals(List.of("5 minutes", "1 hour", "No limit"),
            window.choices().stream().map(Modals.Choice::label).toList());
        assertEquals(2, FormBuilder.stepCount(plan));
        assertTrue(FormBuilder.validate(plan, Map.of(
            "users", "[\"user-sam\"]", "question", "What do you do?")).isEmpty(),
            "no option is a free text prompt");
    }

    @Test
    @DisplayName("the player feed lists each user by id, the players before the GM users")
    void playersComeFirst() {
        ObjectNode answer = new ObjectMapper().createObjectNode();
        ArrayNode users = answer.putArray("users");
        users.addObject().put("id", "user-gm").put("name", "Gamemaster").put("role", 4);
        users.addObject().put("id", "user-sam").put("name", "Sam").put("role", 1);
        users.addObject().put("id", "user-alex").put("name", "Alex").put("role", 2);

        FoundryRelayClient relay = mock(FoundryRelayClient.class);
        GuildConfigRepository guilds = mock(GuildConfigRepository.class);
        GuildConfig guild = new GuildConfig();
        guild.guildId = "g1";
        guild.clientId = "client-a";
        when(guilds.findByGuildId("g1")).thenReturn(Optional.of(guild));
        when(relay.get(any(), eq("/users"), anyMap())).thenReturn(answer);

        FormPlan plan = plan(RelayPickerFeeds.of(guilds, relay, mock(ActiveActorService.class)));

        List<Modals.Choice> choices = plan.field("users").choices();
        assertEquals(List.of("user-sam", "user-alex", "user-gm"), choices.stream().map(Modals.Choice::value).toList());
        assertEquals(List.of("Sam", "Alex", "Gamemaster"), choices.stream().map(Modals.Choice::label).toList());
    }
}
