package io.github.threehats.portal.menu;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.interaction.ComponentView;
import io.github.threehats.portal.menu.feed.ChoiceListSource;
import io.github.threehats.portal.menu.feed.RelayPickerFeeds;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.relay.FoundryRelayClient;
import io.github.threehats.portal.relay.RelayException;
import io.github.threehats.portal.service.ActiveActorService;
import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.components.selections.StringSelectMenu;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Proves that a list above the Discord option limit pages instead of losing entries.
 *
 * <p>The numbers come from a real character in the user's world. It holds 113 items, 41 of
 * them feats and 36 of them spells.
 */
class PickerTest {

    private static final int REAL_ITEM_COUNT = 113;

    private static List<PickerItem> inventory() {
        List<PickerItem> items = new ArrayList<>(REAL_ITEM_COUNT);
        for (int i = 1; i <= 41; i++) {
            items.add(PickerItem.of("feat-" + i, "Feat " + i, "feature"));
        }
        for (int i = 1; i <= 36; i++) {
            items.add(PickerItem.of("spell-" + i, "Fireball variant " + i, "spell"));
        }
        for (int i = 1; i <= 36; i++) {
            items.add(PickerItem.of("gear-" + i, "Gear " + i, "equipment"));
        }
        return items;
    }

    @Test
    void pagesTheWholeListAndLosesNothing() {
        List<PickerItem> all = inventory();
        assertEquals(REAL_ITEM_COUNT, all.size());

        List<String> seen = new ArrayList<>();
        int pages = Picker.page(all, null, 0).pageCount();
        for (int i = 0; i < pages; i++) {
            Picker.page(all, null, i).items().forEach(item -> seen.add(item.id()));
        }

        assertEquals(5, pages);
        assertEquals(REAL_ITEM_COUNT, seen.size());
        assertEquals(all.stream().map(PickerItem::id).toList(), seen);
    }

    @Test
    void neverPutsMoreThanTheDiscordLimitOnOnePage() {
        Picker.Page page = Picker.page(inventory(), null, 0);

        assertEquals(Picker.PAGE_SIZE, page.items().size());
        assertEquals(25, Picker.PAGE_SIZE);
    }

    @Test
    void statesThePositionAndTheTotalOnEveryPage() {
        Picker.Page first = Picker.page(inventory(), null, 0);
        Picker.Page last = Picker.page(inventory(), null, 4);

        assertEquals("Page 1 of 5 — 1 to 25 of 113.", first.indicator());
        assertEquals("Page 5 of 5 — 101 to 113 of 113.", last.indicator());
        assertFalse(first.hasPrev());
        assertTrue(first.hasNext());
        assertTrue(last.hasPrev());
        assertFalse(last.hasNext());
    }

    @Test
    void clampsAPageIndexOutOfRange() {
        assertEquals(0, Picker.page(inventory(), null, -3).index());
        assertEquals(4, Picker.page(inventory(), null, 99).index());
    }

    @Test
    void searchesTheWholeListNotOnlyTheFirstPage() {
        Picker.Page page = Picker.page(inventory(), "gear", 0);

        assertEquals(36, page.matches());
        assertEquals(REAL_ITEM_COUNT, page.total());
        assertEquals(2, page.pageCount());
        assertTrue(page.indicator().contains("36 matches"));
        assertTrue(page.indicator().contains("113 entries"));
    }

    @Test
    void putsAPrefixMatchFirst() {
        List<PickerItem> items = List.of(
            PickerItem.of("a", "Greater Fireball"),
            PickerItem.of("b", "Fireball"),
            PickerItem.of("c", "Ring of Fireball"));

        List<PickerItem> matched = Picker.filter(items, "fireball");

        assertEquals("b", matched.get(0).id());
        assertEquals(3, matched.size());
    }

    @Test
    void searchesTheDetailAndTheIdAsWell() {
        Picker.Page page = Picker.page(inventory(), "equipment", 0);

        assertEquals(36, page.matches());
    }

    @Test
    void reportsAnEmptySearchWithoutHidingTheTotal() {
        Picker.Page page = Picker.page(inventory(), "nothing matches this", 0);

        assertTrue(page.isEmpty());
        assertEquals("No entry matches `nothing matches this`. The list holds 113 entries.",
            page.indicator());
    }

    @Test
    void buildsAPanelWithPageButtonsAndASearchButton() {
        Picker.Page page = Picker.page(inventory(), null, 1);
        ComponentView view = Picker.view(page, "Items", "Choose an item…",
            MenuIds.PICK, "~pi0123456789", true);

        StringSelectMenu menu = Fakes.select(view, MenuIds.PICK);
        assertEquals(25, menu.getOptions().size());
        assertTrue(Fakes.has(view, MenuIds.PREV));
        assertTrue(Fakes.has(view, MenuIds.NEXT));
        assertTrue(Fakes.has(view, MenuIds.SEARCH));
        assertTrue(Fakes.has(view, MenuIds.BACK));
        assertTrue(view.toPlainText().contains("Page 2 of 5"));
    }

    @Test
    void disablesThePageButtonThatHasNoTarget() {
        ComponentView first = Picker.view(Picker.page(inventory(), null, 0), "Items", null,
            MenuIds.PICK, "~pi0123456789", true);

        Button prev = Fakes.button(first, MenuIds.PREV);
        Button next = Fakes.button(first, MenuIds.NEXT);

        assertTrue(prev.isDisabled());
        assertFalse(next.isDisabled());
    }

    @Test
    void showsAClearButtonOnlyWhileASearchIsActive() {
        ComponentView plain = Picker.view(Picker.page(inventory(), null, 0), "Items", null,
            MenuIds.PICK, "~pi0123456789", true);
        ComponentView searched = Picker.view(Picker.page(inventory(), "gear", 0), "Items", null,
            MenuIds.PICK, "~pi0123456789", true);

        assertFalse(Fakes.has(plain, MenuIds.CLEAR));
        assertTrue(Fakes.has(searched, MenuIds.CLEAR));
    }

    @Test
    void keepsTheControlRowInsideTheDiscordLimit() {
        Picker.Page page = Picker.page(inventory(), "gear", 0);

        assertTrue(Picker.controls(page, "~pi0123456789", true).size() <= 5);
    }

    @Test
    void showsACloseControlAtTheTopLevelAndABackControlBelowIt() {
        ComponentView top = Picker.view(Picker.page(inventory(), null, 0), "Items", null,
            MenuIds.PICK, "~pi0123456789", false);

        assertTrue(Fakes.has(top, MenuIds.CLOSE));
        assertFalse(Fakes.has(top, MenuIds.BACK));
    }

    @Test
    void showsNoSelectMenuWhenNothingMatches() {
        ComponentView view = Picker.view(Picker.page(inventory(), "zzz", 0), "Items", null,
            MenuIds.PICK, "~pi0123456789", true);

        assertTrue(Fakes.selects(view).isEmpty());
        assertTrue(Fakes.has(view, MenuIds.CLEAR));
    }

    @Test
    void cutsALongLabelToTheOptionLimit() {
        String longName = "x".repeat(250);
        Picker.Page page = Picker.page(List.of(PickerItem.of("id", longName)), null, 0);

        StringSelectMenu menu = Picker.select(page, MenuIds.PICK, "~pi0123456789", null);

        assertEquals(100, menu.getOptions().get(0).getLabel().length());
    }

    @Test
    void handlesAnEmptySourceWithoutFailing() {
        Picker.Page page = Picker.page(List.of(), null, 0);

        assertTrue(page.isEmpty());
        assertEquals(1, page.pageCount());
        assertEquals("The list holds no entry.", page.indicator());
    }

    // ------------------------------------------------------------------ feeds

    private static final String GUILD = "900";

    private FoundryRelayClient relay;
    private GuildConfigRepository guilds;
    private GuildConfig guild;
    private ActiveActorService activeActors;

    private RelayPickerFeeds feeds() {
        relay = mock(FoundryRelayClient.class);
        guilds = mock(GuildConfigRepository.class);
        activeActors = mock(ActiveActorService.class);
        guild = new GuildConfig();
        guild.guildId = GUILD;
        guild.clientId = "client-a";
        when(guilds.findByGuildId(GUILD)).thenReturn(Optional.of(guild));
        return RelayPickerFeeds.of(guilds, relay, activeActors);
    }

    private static JsonNode scenes(String name) throws Exception {
        return new ObjectMapper().readTree("{\"scenes\":[{\"_id\":\"s1\",\"name\":\"" + name + "\"}]}");
    }

    @Test
    void anotherFoundryUserNeverGetsTheListThatAGmLoaded() throws Exception {
        RelayPickerFeeds feeds = feeds();
        when(relay.get(any(), eq("/scene"), anyMap())).thenReturn(scenes("Lair"));

        feeds.items(RelayPickerFeeds.SCENES, MenuContext.of(GUILD, "d1", "fGm", true));
        feeds.items(RelayPickerFeeds.SCENES, MenuContext.of(GUILD, "d2", "fPlayer", false));
        feeds.items(RelayPickerFeeds.SCENES, MenuContext.of(GUILD, "d1", "fGm", true));

        verify(relay, times(2)).get(any(), eq("/scene"), anyMap());
    }

    @Test
    void theGmFlagAloneSeparatesTwoLists() throws Exception {
        RelayPickerFeeds feeds = feeds();
        when(relay.get(any(), eq("/scene"), anyMap())).thenReturn(scenes("Lair"));

        feeds.items(RelayPickerFeeds.SCENES, MenuContext.of(GUILD, "d1", "fUser", true));
        feeds.items(RelayPickerFeeds.SCENES, MenuContext.of(GUILD, "d1", "fUser", false));

        verify(relay, times(2)).get(any(), eq("/scene"), anyMap());
    }

    @Test
    void aWorldSwitchAloneSeparatesTwoLists() throws Exception {
        RelayPickerFeeds feeds = feeds();
        when(relay.get(any(), eq("/scene"), anyMap())).thenReturn(scenes("Lair"));
        MenuContext player = MenuContext.of(GUILD, "d2", "fPlayer", false);

        feeds.items(RelayPickerFeeds.SCENES, player);
        guild.clientId = "client-b";
        feeds.items(RelayPickerFeeds.SCENES, player);

        verify(relay, times(2)).get(any(), eq("/scene"), anyMap());
    }

    @Test
    void anActorFeedWithNoActorIsNotStored() throws Exception {
        RelayPickerFeeds feeds = feeds();
        when(activeActors.uuid(any(), eq("d2"))).thenReturn(null).thenReturn("Actor.a1");
        when(relay.get(any(), eq("/effects"), anyMap())).thenReturn(
            new ObjectMapper().readTree("{\"effects\":[{\"id\":\"e1\",\"name\":\"Bless\"}]}"));
        MenuContext player = MenuContext.of(GUILD, "d2", "fPlayer", false);

        assertTrue(feeds.items(RelayPickerFeeds.ACTOR_EFFECTS, player).isEmpty());
        assertEquals("e1", feeds.items(RelayPickerFeeds.ACTOR_EFFECTS, player).get(0).id());
        feeds.items(RelayPickerFeeds.ACTOR_EFFECTS, player);

        verify(activeActors, times(2)).uuid(any(), eq("d2"));
        verify(relay, times(1)).get(any(), eq("/effects"), anyMap());
    }

    @Test
    void anUnlinkedUserGetsAnEmptyListAndNoRelayCall() {
        RelayPickerFeeds feeds = feeds();
        ChoiceListSource choices = ChoiceListSource.of(guilds, relay);
        MenuContext unlinked = MenuContext.of(GUILD, "d3", null, false);

        assertTrue(feeds.items(RelayPickerFeeds.SCENES, unlinked).isEmpty());
        assertTrue(choices.resolve(ChoiceListSource.STATUSES, unlinked).isEmpty());
        verifyNoInteractions(relay);
    }

    @Test
    void aFailedLoadIsNotStored() throws Exception {
        RelayPickerFeeds feeds = feeds();
        when(relay.get(any(), eq("/scene"), anyMap()))
            .thenThrow(new RelayException("relay down"))
            .thenReturn(scenes("Lair"));
        MenuContext player = MenuContext.of(GUILD, "d2", "fPlayer", false);

        assertTrue(feeds.items(RelayPickerFeeds.SCENES, player).isEmpty());
        assertEquals("s1", feeds.items(RelayPickerFeeds.SCENES, player).get(0).id());
        feeds.items(RelayPickerFeeds.SCENES, player);

        verify(relay, times(2)).get(any(), eq("/scene"), anyMap());
    }

    @Test
    void aFailedChoiceListIsNotStored() throws Exception {
        feeds();
        ChoiceListSource choices = ChoiceListSource.of(guilds, relay);
        when(relay.get(any(), eq("/effects/list"), anyMap()))
            .thenThrow(new RelayException("relay down"))
            .thenReturn(new ObjectMapper().readTree("{\"effects\":[{\"id\":\"prone\",\"name\":\"Prone\"}]}"));
        MenuContext player = MenuContext.of(GUILD, "d2", "fPlayer", false);

        assertTrue(choices.resolve(ChoiceListSource.STATUSES, player).isEmpty());
        assertEquals(1, choices.resolve(ChoiceListSource.STATUSES, player).size());
        choices.resolve(ChoiceListSource.STATUSES, player);

        verify(relay, times(2)).get(any(), eq("/effects/list"), anyMap());
    }

    @Test
    void theSceneTokenFeedBuildsEachUuidAndHidesAHiddenTokenFromAPlayer() throws Exception {
        RelayPickerFeeds feeds = feeds();
        when(relay.get(any(), eq("/canvas/tokens"), anyMap())).thenReturn(new ObjectMapper().readTree(
            "{\"sceneId\":\"s1\",\"data\":["
                + "{\"_id\":\"t1\",\"name\":\"Goblin\",\"hidden\":false},"
                + "{\"_id\":\"t2\",\"name\":\"Lurker\",\"hidden\":true}]}"));

        List<PickerItem> player = feeds.items(RelayPickerFeeds.SCENE_TOKENS, MenuContext.of(GUILD, "d2", "fPlayer", false));
        List<PickerItem> gm = feeds.items(RelayPickerFeeds.SCENE_TOKENS, MenuContext.of(GUILD, "d1", "fGm", true));

        assertEquals(List.of("Scene.s1.Token.t1"), player.stream().map(PickerItem::id).toList());
        assertEquals(List.of("Scene.s1.Token.t1", "Scene.s1.Token.t2"), gm.stream().map(PickerItem::id).toList());
        assertEquals("Hidden token", gm.get(1).detail());
    }
}
