package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.threehats.portal.interaction.TestBotSelectInteraction;
import io.github.threehats.portal.menu.CapabilitySearch;
import io.github.threehats.portal.menu.LocalAction;
import io.github.threehats.portal.menu.MenuAction;
import io.github.threehats.portal.menu.MenuContext;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.relay.FoundryRelayClient;
import io.github.threehats.portal.relay.RelayException;
import io.github.threehats.portal.service.GuildContextService;
import io.github.threehats.portal.service.LinkLookup;
import net.dv8tion.jda.api.components.MessageTopLevelComponent;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.container.Container;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Proves that Grant currency sends one call for each actor and denomination, and reports one line for each actor. */
class CurrencyGrantTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final List<CurrencyGrant.Target> PARTY = List.of(
        new CurrencyGrant.Target("Actor.a", "Ana"),
        new CurrencyGrant.Target("Actor.b", "Bo"),
        new CurrencyGrant.Target("Actor.c", "Cy"));

    private static Map<String, Long> goldAndSilver() {
        Map<String, Long> amounts = new LinkedHashMap<>();
        amounts.put("gp", 10L);
        amounts.put("sp", 5L);
        return amounts;
    }

    @Test
    @DisplayName("3 actors and 2 denominations give 6 calls, and one failure shows in the report")
    void sendsOneCallForEachActorAndDenomination() {
        List<String> calls = new ArrayList<>();
        List<CurrencyGrant.Outcome> outcomes = CurrencyGrant.grant(PARTY, goldAndSilver(),
            (uuid, denomination, amount) -> {
                calls.add(uuid + " " + amount + " " + denomination);
                if (uuid.equals("Actor.b") && denomination.equals("sp")) {
                    throw new RelayException("Actor not found", 404, true);
                }
            });

        assertEquals(List.of(
            "Actor.a 10 gp", "Actor.a 5 sp",
            "Actor.b 10 gp", "Actor.b 5 sp",
            "Actor.c 10 gp", "Actor.c 5 sp"), calls, "a failure must not stop the next call");
        assertEquals(6, outcomes.size());
        assertEquals(1, CurrencyGrant.failures(outcomes));

        assertEquals("""
            - Ana: 10 gp, 5 sp
            - Bo: 10 gp
            - **Failed:** Bo: 5 sp. Actor not found
            - Cy: 10 gp, 5 sp
            2 of 3 actors got all the coins.""", CurrencyGrant.report(outcomes));
    }

    @Test
    @DisplayName("5 actors and 3 coins give one line for each actor")
    void reportsOneLineForEachActor() {
        List<CurrencyGrant.Target> five = new ArrayList<>(PARTY);
        five.add(new CurrencyGrant.Target("Actor.d", "Dee"));
        five.add(new CurrencyGrant.Target("Actor.e", "Eli"));
        Map<String, Long> coins = goldAndSilver();
        coins.put("cp", 3L);
        List<CurrencyGrant.Outcome> outcomes = CurrencyGrant.grant(five, coins, (uuid, denomination, amount) -> { });

        List<String> lines = CurrencyGrant.report(outcomes).lines().toList();
        assertEquals(6, lines.size(), lines.toString());
        assertEquals("- Ana: 10 gp, 5 sp, 3 cp", lines.get(0));
        assertEquals("- Eli: 10 gp, 5 sp, 3 cp", lines.get(4));
        assertEquals("All 5 actors got the coins.", lines.get(5));
    }

    @Test
    @DisplayName("a grant to one actor with no failure says that the actor got the coins")
    void reportsFullSuccess() {
        List<CurrencyGrant.Outcome> outcomes = CurrencyGrant.grant(PARTY.subList(0, 1),
            Map.of("pp", 1L), (uuid, denomination, amount) -> { });
        assertEquals("- Ana: 1 pp\nThe actor got the coins.", CurrencyGrant.report(outcomes));
    }

    @Test
    @DisplayName("the form leaves empty fields and zeros out, in form order")
    void parsesTheAmounts() {
        Map<String, String> typed = new LinkedHashMap<>();
        typed.put("cp", " 3 ");
        typed.put("gp", "10");
        typed.put("sp", "");
        typed.put("pp", "0");
        CurrencyGrant.Amounts amounts = CurrencyGrant.Amounts.parse(typed);

        assertNull(amounts.error());
        assertEquals(List.of("gp", "cp"), List.copyOf(amounts.values().keySet()));
        assertEquals("gp=10,cp=3", amounts.encode());
        assertEquals("10 gp and 3 cp", amounts.describe());
        assertEquals(amounts.values(), CurrencyGrant.Amounts.decode(amounts.encode()).values(),
            "the select id must carry the same amounts");
    }

    @Test
    @DisplayName("the form refuses no amount, text, a negative and a value that is too large")
    void refusesBadAmounts() {
        assertEquals("Give an amount of more than 0 in at least one field.",
            CurrencyGrant.Amounts.parse(Map.of("gp", " ")).error());
        assertEquals("Gold (gp) needs a whole number. You gave `lots`.",
            CurrencyGrant.Amounts.parse(Map.of("gp", "lots")).error());
        assertEquals("Silver (sp) must be from 0 to 999999.",
            CurrencyGrant.Amounts.parse(Map.of("sp", "-4")).error());
        assertEquals("Copper (cp) must be from 0 to 999999.",
            CurrencyGrant.Amounts.parse(Map.of("cp", "1000000")).error());
        assertTrue(CurrencyGrant.Amounts.decode("gp=abc").error() != null,
            "a replayed select id is read with the same rules");
    }

    @Test
    @DisplayName("the select id stays inside the Discord limit of 100 characters")
    void selectIdFits() {
        Map<String, String> typed = new LinkedHashMap<>();
        CurrencyGrant.DENOMINATIONS.keySet().forEach(key -> typed.put(key, "999999"));
        String id = CurrencyGrant.PICK + CurrencyGrant.Amounts.parse(typed).encode();
        assertTrue(id.length() <= 100, id);
    }

    @Test
    @DisplayName("only a GM of a dnd5e world finds Grant currency")
    void onlyADnd5eGmFindsTheControl() {
        MenuContext gm = new MenuContext("guild", "user", "f1", true, "dnd5e", Set.of());
        MenuContext player = new MenuContext("guild", "user", "f1", false, "dnd5e", Set.of());
        MenuContext otherSystem = new MenuContext("guild", "user", "f1", true, "pf2e", Set.of());
        MenuContext noWriteScope = new MenuContext("guild", "user", "f1", true, "dnd5e", Set.of("dnd5e:read"));

        assertTrue(offered(gm).contains(CurrencyGrant.GRANT));
        assertFalse(offered(player).contains(CurrencyGrant.GRANT));
        assertFalse(offered(otherSystem).contains(CurrencyGrant.GRANT));
        assertFalse(offered(noWriteScope).contains(CurrencyGrant.GRANT));
    }

    @Test
    @DisplayName("a pick removes the select before the first call")
    void removesTheSelectBeforeTheCalls() {
        GuildConfig guild = new GuildConfig();
        CurrencyGrant grant = new CurrencyGrant();
        grant.guildCtx = mock(GuildContextService.class);
        grant.links = mock(LinkLookup.class);
        grant.relay = mock(FoundryRelayClient.class);
        when(grant.guildCtx.resolve(any())).thenReturn(Optional.of(guild));
        when(grant.guildCtx.requireFoundryGm(any())).thenReturn(true);
        when(grant.links.require(eq(guild), any())).thenReturn(Optional.of("f1"));
        when(grant.relay.get(eq(guild), eq("/actors/summary"), any())).thenReturn(actors(2));

        TestBotSelectInteraction event = new TestBotSelectInteraction(
            CurrencyGrant.PICK + "gp=10", List.of("Actor.0", "Actor.1"), "user", "guild", false);
        List<String> shownAtCall = new ArrayList<>();
        doAnswer(call -> {
            List<MessageTopLevelComponent> shown = event.getCapturedV2Components();
            shownAtCall.add(holdsSelect(shown) ? "select" : shown.toString());
            return null;
        }).when(grant.relay).post(eq(guild), eq("/dnd5e/modify-currency"), anyMap(), any());

        grant.handleSelect(event);

        assertEquals(2, shownAtCall.size());
        for (String shown : shownAtCall) {
            assertTrue(shown.contains("Granting…"),
                "the edit without the select must come before each call, got: " + shown);
        }
        verify(grant.relay, times(2)).post(eq(guild), eq("/dnd5e/modify-currency"), anyMap(), any());
        String shown = event.getCapturedV2Components().toString();
        assertTrue(shown.contains("Granting…"), shown);
        assertTrue(shown.contains("All 2 actors got the coins."), shown);
    }

    @Test
    @DisplayName("two picks on the same message send the grant once")
    void secondPickOnTheSameMessageSendsNothing() {
        GuildConfig guild = new GuildConfig();
        CurrencyGrant grant = new CurrencyGrant();
        grant.guildCtx = mock(GuildContextService.class);
        grant.links = mock(LinkLookup.class);
        grant.relay = mock(FoundryRelayClient.class);
        when(grant.guildCtx.resolve(any())).thenReturn(Optional.of(guild));
        when(grant.guildCtx.requireFoundryGm(any())).thenReturn(true);
        when(grant.links.require(eq(guild), any())).thenReturn(Optional.of("f1"));
        when(grant.relay.get(eq(guild), eq("/actors/summary"), any())).thenReturn(actors(2));

        String pick = CurrencyGrant.PICK + "gp=10,sp=5";
        List<String> chosen = List.of("Actor.0", "Actor.1");
        grant.handleSelect(new TestBotSelectInteraction(pick, chosen, "user", "guild", false)
            .withMessageId("m1"));
        TestBotSelectInteraction second = new TestBotSelectInteraction(pick, chosen, "user", "guild", false)
            .withMessageId("m1");
        grant.handleSelect(second);

        verify(grant.relay, times(4)).post(eq(guild), eq("/dnd5e/modify-currency"), anyMap(), any());
        assertTrue(second.getCapturedV2Components().isEmpty(), "the second pick must not edit the message");

        grant.handleSelect(new TestBotSelectInteraction(pick, chosen, "user", "guild", false)
            .withMessageId("m2"));
        verify(grant.relay, times(8)).post(eq(guild), eq("/dnd5e/modify-currency"), anyMap(), any());
    }

    @Test
    @DisplayName("the bot forgets the message of a grant after 15 minutes")
    void oldGrantsAreForgotten() {
        GuildConfig guild = new GuildConfig();
        CurrencyGrant grant = new CurrencyGrant();
        grant.guildCtx = mock(GuildContextService.class);
        grant.links = mock(LinkLookup.class);
        grant.relay = mock(FoundryRelayClient.class);
        when(grant.guildCtx.resolve(any())).thenReturn(Optional.of(guild));
        when(grant.guildCtx.requireFoundryGm(any())).thenReturn(true);
        when(grant.links.require(eq(guild), any())).thenReturn(Optional.of("f1"));
        when(grant.relay.get(eq(guild), eq("/actors/summary"), any())).thenReturn(actors(1));
        long[] now = {1_000_000L};
        grant.clock = () -> now[0];
        String pick = CurrencyGrant.PICK + "gp=10";

        grant.handleSelect(new TestBotSelectInteraction(pick, List.of("Actor.0"), "user", "guild", false)
            .withMessageId("m1"));
        now[0] += CurrencyGrant.GRANT_MEMORY_MS - 1;
        grant.handleSelect(new TestBotSelectInteraction(pick, List.of("Actor.0"), "user", "guild", false)
            .withMessageId("m2"));
        assertEquals(Set.of("m1", "m2"), grant.granted.keySet());

        now[0] += 2;
        grant.handleSelect(new TestBotSelectInteraction(pick, List.of("Actor.0"), "user", "guild", false)
            .withMessageId("m3"));

        assertEquals(Set.of("m2", "m3"), grant.granted.keySet());
    }

    @Test
    @DisplayName("a world with 30 actors shows 25, characters first, and says that the list is cut")
    void saysWhenTheActorListIsCut() {
        CurrencyGrant.ActorChoices choices = CurrencyGrant.actorChoices(actors(30));
        CurrencyGrant.Amounts gold = CurrencyGrant.Amounts.parse(Map.of("gp", "10"));

        assertEquals(25, choices.options().size());
        assertEquals(30, choices.total());
        assertEquals("character", choices.options().get(0).getDescription());
        assertEquals("### Grant currency\nGive 10 gp to each actor that you choose.\n"
            + "The list shows 25 of 30 actors. Characters come first.", CurrencyGrant.prompt(gold, choices));

        CurrencyGrant.ActorChoices few = CurrencyGrant.actorChoices(actors(3));
        assertEquals("### Grant currency\nGive 10 gp to each actor that you choose.",
            CurrencyGrant.prompt(gold, few), "a list that is not cut adds no line");
    }

    /** An actor summary with {@code count} rows. The last row is the one character. */
    private static JsonNode actors(int count) {
        ObjectNode answer = MAPPER.createObjectNode();
        ArrayNode rows = answer.putArray("actors");
        for (int i = 0; i < count; i++) {
            rows.addObject().put("uuid", "Actor." + i).put("name", "Actor " + i)
                .put("type", i == count - 1 ? "character" : "npc");
        }
        return answer;
    }

    private static boolean holdsSelect(List<MessageTopLevelComponent> components) {
        for (MessageTopLevelComponent top : components) {
            if (top instanceof ActionRow) return true;
            if (top instanceof Container container
                && container.getComponents().stream().anyMatch(c -> c instanceof ActionRow)) {
                return true;
            }
        }
        return false;
    }

    private static List<String> offered(MenuContext ctx) {
        List<LocalAction> declared = new ArrayList<>(CurrencyGrant.ACTIONS);
        List<MenuAction> all = CapabilitySearch.merge(List.of(), declared, ctx);
        return all.stream().map(MenuAction::id).toList();
    }
}
