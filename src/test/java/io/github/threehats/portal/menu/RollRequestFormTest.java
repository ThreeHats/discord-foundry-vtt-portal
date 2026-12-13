package io.github.threehats.portal.menu;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.threehats.portal.capability.CapabilityRegistry;
import io.github.threehats.portal.capability.FieldKind;
import io.github.threehats.portal.capability.OverlayLoader;
import io.github.threehats.portal.capability.ParamPlan;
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
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Proves that the roll request form collects the actors, a formula, a label, the visibility and the answer window. */
class RollRequestFormTest {

    private static final String ID = "post_rolls_request";

    private static final CapabilityRegistry REGISTRY =
        CapabilityRegistry.of(OverlayLoader.fromClasspath());

    private static MenuContext gm(String system) {
        return new MenuContext("g1", "u1", "f1", true, system, Set.of());
    }

    private static FormPlan plan(MenuContext ctx) {
        RegistryCatalog catalog = RegistryCatalog.of(REGISTRY, ChoiceListSource.of(null, null),
            FixedFeeds.serving(RelayPickerFeeds.CHARACTERS,
                List.of(PickerItem.of("Actor.vex", "Vex"), PickerItem.of("Actor.orin", "Orin"))));
        CapabilityView view = catalog.find(ID, ctx).orElse(null);
        assertNotNull(view, ID + " must be in the overlay");
        return catalog.plan(view, ctx);
    }

    @Test
    @DisplayName("a dnd5e world gets the actors, the ability checks and saves, a label, the visibility and the answer window")
    void dnd5eFormHasTheFields() {
        FormPlan plan = plan(gm("dnd5e"));

        assertEquals(FieldKind.MULTI, plan.field("characters").kind());
        assertEquals(List.of("Actor.vex", "Actor.orin"),
            plan.field("characters").choices().stream().map(Modals.Choice::value).toList());

        ParamField formula = plan.field("formula");
        assertEquals(FieldKind.SUGGEST, formula.kind());
        List<String> values = formula.choices().stream().map(Modals.Choice::value).toList();
        assertEquals(13, values.size(), "six checks, six saves and Other");
        assertTrue(values.contains("1d20 + @abilities.dex.mod"));
        assertTrue(values.contains("1d20 + @abilities.wis.save.value"));
        assertEquals(ParamPlan.OTHER_CHOICE, values.get(values.size() - 1));

        assertFalse(plan.field("label").required());
        ParamField visibility = plan.field("visibility");
        assertFalse(visibility.required());
        assertEquals(List.of("public", "gm-only"),
            visibility.choices().stream().map(Modals.Choice::value).toList());

        ParamField window = plan.field("timeoutSeconds");
        assertEquals(FieldKind.CHOICE, window.kind());
        assertEquals("Answer window", window.label());
        assertFalse(window.required());
        assertEquals(List.of("300", "3600", "0"),
            window.choices().stream().map(Modals.Choice::value).toList());
        assertEquals(List.of("5 minutes", "1 hour", "No limit"),
            window.choices().stream().map(Modals.Choice::label).toList());
    }

    @Test
    @DisplayName("a world of another system types the formula")
    void otherSystemTypesTheFormula() {
        FormPlan plan = plan(gm("pf2e"));

        assertNull(plan.field("formula"));
        assertEquals(FieldKind.TEXT, plan.field("formula.other").kind());
    }

    @Test
    @DisplayName("a world with 40 NPCs before the party lists the characters first, in the picker")
    void lateCharactersComeFirstInThePicker() {
        ObjectNode answer = new ObjectMapper().createObjectNode();
        ArrayNode actors = answer.putArray("actors");
        for (int i = 1; i <= 40; i++) {
            actors.addObject().put("uuid", "Actor.npc" + i).put("name", "Goblin " + i).put("type", "npc");
        }
        actors.addObject().put("uuid", "Actor.vex").put("name", "Vex").put("type", "character");
        actors.addObject().put("uuid", "Actor.orin").put("name", "Orin").put("type", "character");

        FoundryRelayClient relay = mock(FoundryRelayClient.class);
        GuildConfigRepository guilds = mock(GuildConfigRepository.class);
        GuildConfig guild = new GuildConfig();
        guild.guildId = "g1";
        guild.clientId = "client-a";
        when(guilds.findByGuildId("g1")).thenReturn(Optional.of(guild));
        ObjectNode characterAnswer = new ObjectMapper().createObjectNode();
        ArrayNode characterRows = characterAnswer.putArray("actors");
        actors.forEach(row -> { if ("character".equals(row.path("type").asText())) characterRows.add(row); });
        when(relay.get(any(), eq("/actors/summary"), anyMap())).thenAnswer(call -> {
            java.util.Map<?, ?> query = call.getArgument(2);
            return "character".equals(query.get("actorType")) ? characterAnswer : answer;
        });
        RelayPickerFeeds feeds = RelayPickerFeeds.of(guilds, relay, mock(ActiveActorService.class));

        MenuContext ctx = gm("dnd5e");
        RegistryCatalog catalog = RegistryCatalog.of(REGISTRY, ChoiceListSource.of(null, null), feeds);
        FormPlan plan = catalog.plan(catalog.find(ID, ctx).orElseThrow(), ctx);

        ParamField characters = plan.field("characters");
        assertEquals(FieldKind.PICK_MANY, characters.kind());
        List<String> values = catalog.items(characters.source(), ctx).stream().map(PickerItem::id).toList();
        assertEquals(42, values.size());
        assertEquals(List.of("Actor.vex", "Actor.orin"), values.subList(0, 2));
        assertEquals("Actor.npc1", values.get(2));
    }
}
