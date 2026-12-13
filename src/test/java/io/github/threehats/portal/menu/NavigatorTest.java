package io.github.threehats.portal.menu;

import io.github.threehats.portal.capability.AccessLevel;
import io.github.threehats.portal.capability.RenderKind;
import io.github.threehats.portal.commands.SettingsHub;
import io.github.threehats.portal.format.Modals;
import io.github.threehats.portal.interaction.ComponentView;
import io.github.threehats.portal.interaction.TestBotModalInteraction;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.components.buttons.ButtonStyle;
import net.dv8tion.jda.api.components.selections.StringSelectMenu;
import net.dv8tion.jda.api.components.textdisplay.TextDisplay;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Proves the drill down, the Back control at every level and the recovery of a lost panel. */
class NavigatorTest {

    private static final List<Modals.Choice> SKILLS = List.of(
        Modals.Choice.of("ath", "Athletics"),
        Modals.Choice.of("acr", "Acrobatics"));

    private MenuStateCache cache;
    private Fakes.Catalog catalog;
    private Navigator nav;
    private MenuContext player;
    private MenuContext gm;

    private static CapabilityView cap(String id, String label, String group, AccessLevel access) {
        return new CapabilityView(id, label, MenuHub.SHEET, group, access, null,
            RenderKind.ROLL, "dnd5e:read", "Rolls " + label + ".");
    }

    @BeforeEach
    void setUp() {
        cache = new MenuStateCache(200, Duration.ofMinutes(30), System::currentTimeMillis);
        catalog = new Fakes.Catalog();
        catalog.add(cap("skill_check", "Skill check", "Checks", AccessLevel.PLAYER),
            new FormPlan("skill_check", "Skill check",
                List.of(ParamField.choice("skill", "Skill", true, SKILLS),
                        ParamField.bool("advantage", "Advantage", false))));
        catalog.add(cap("ability_save", "Ability save", "Checks", AccessLevel.PLAYER),
            FormPlan.empty("ability_save", "Ability save"));
        catalog.add(cap("kill_actor", "Kill actor", "Danger", AccessLevel.DESTRUCTIVE),
            FormPlan.empty("kill_actor", "Kill actor"));
        catalog.add(cap("use_item", "Use item", "Items", AccessLevel.PLAYER),
            new FormPlan("use_item", "Use item",
                List.of(ParamField.pick("itemUuid", "Item", true, "actor.items"))));
        catalog.feed("actor.items", Fakes.items("Item", 113));
        nav = new Navigator(cache, catalog);
        player = new MenuContext("g1", "u1", "f1", false, "dnd5e", Set.of("dnd5e:read"));
        gm = new MenuContext("g1", "u2", "f2", true, "dnd5e", Set.of("dnd5e:read"));
    }

    private static String idOf(ComponentView view, String action) {
        return Fakes.select(view, action).getCustomId();
    }

    @Test
    void aServerAdminWithNoLinkGetsOnlyThePairingAndSettingsPages() {
        MenuContext admin = new MenuContext("g1", "u3", null, false, "dnd5e", Set.of("dnd5e:read"), true);

        assertEquals(List.of(), catalog.groups(MenuHub.SHEET, admin));
        assertTrue(catalog.find("skill_check", admin).isEmpty());
        assertTrue(catalog.find("kill_actor", admin).isEmpty());
        assertEquals(Navigator.Kind.EXPIRED, nav.start("skill_check", admin).kind());

        List<String> settings = SettingsHub.ACTIONS.stream()
            .filter(action -> action.visibleTo(admin)).map(LocalAction::id).toList();
        assertEquals(List.of("settings:connect", "settings:world", "settings:channels",
            "settings:streaming", "settings:whispersync", "settings:hpalert"), settings);
    }

    @Test
    void opensAHubOnItsGroupList() {
        Navigator.Panel panel = nav.open(MenuHub.SHEET, player);

        assertEquals(Navigator.Kind.PANEL, panel.kind());
        StringSelectMenu groups = Fakes.select(panel.view(), MenuIds.GROUP);
        assertEquals(List.of("Checks", "Items"),
            groups.getOptions().stream().map(o -> o.getLabel()).toList());
        assertTrue(panel.view().toPlainText().contains("Character sheet"));
    }

    @Test
    void showsACloseControlAtTheLandingAndABackControlBelowIt() {
        Navigator.Panel landing = nav.open(MenuHub.SHEET, player);
        assertTrue(Fakes.has(landing.view(), MenuIds.CLOSE));
        assertFalse(Fakes.has(landing.view(), MenuIds.BACK));

        Navigator.Panel group = nav.handle(idOf(landing.view(), MenuIds.GROUP), List.of("Items"), player);
        assertTrue(Fakes.has(group.view(), MenuIds.BACK));

        Navigator.Panel pick = nav.handle(idOf(group.view(), MenuIds.CAPABILITY),
            List.of("use_item"), player);
        assertTrue(Fakes.has(pick.view(), MenuIds.BACK));
    }

    @Test
    void hidesAGmActionFromAPlayerAndShowsItToAGm() {
        assertEquals(List.of("Checks", "Items"), catalog.groups(MenuHub.SHEET, player));
        assertEquals(List.of("Checks", "Danger", "Items"), catalog.groups(MenuHub.SHEET, gm));

        Navigator.Panel landing = nav.open(MenuHub.SHEET, gm);
        StringSelectMenu groups = Fakes.select(landing.view(), MenuIds.GROUP);
        assertTrue(groups.getOptions().stream().anyMatch(o -> o.getValue().equals("Danger")));
    }

    @Test
    void hidesAnActionWhoseScopeTheKeyDoesNotGrant() {
        MenuContext noScope = new MenuContext("g1", "u1", "f1", false, "dnd5e", Set.of("other"));

        assertTrue(catalog.groups(MenuHub.SHEET, noScope).isEmpty());
    }

    @Test
    void hidesAnActionOfAnotherGameSystem() {
        Fakes.Catalog only5e = new Fakes.Catalog();
        only5e.add(new CapabilityView("x", "Only 5e", MenuHub.SHEET, "Checks", AccessLevel.PLAYER,
            "dnd5e", RenderKind.ROLL, null, ""), FormPlan.empty("x", "Only 5e"));
        MenuContext pf = new MenuContext("g1", "u1", "f1", false, "pf2e", Set.of());

        assertTrue(only5e.groups(MenuHub.SHEET, pf).isEmpty());
        assertEquals(List.of("Checks"), only5e.groups(MenuHub.SHEET, player));
    }

    @Test
    void walksDownToTheFormAndBackUpAgain() {
        Navigator.Panel form = formPanel();

        assertEquals("skill_check", form.state().capabilityId());
        assertEquals(MenuStep.FORM, form.state().step());

        Navigator.Panel backToGroup = nav.handle(
            Fakes.button(form.view(), MenuIds.BACK).getCustomId(), List.of(), player);
        assertEquals(MenuStep.CAPABILITY, backToGroup.state().step());
        assertEquals("Checks", backToGroup.state().group());

        Navigator.Panel backToLanding = nav.handle(
            Fakes.button(backToGroup.view(), MenuIds.BACK).getCustomId(), List.of(), player);
        assertEquals(MenuStep.HUB, backToLanding.state().step());
    }

    @Test
    void opensTheModalOfTheCurrentStep() {
        Navigator.Panel form = formPanel();

        Navigator.Panel modal = nav.handle(
            Fakes.button(form.view(), MenuIds.OPEN).getCustomId(), List.of(), player);

        assertTrue(modal.isModal());
        assertNull(modal.view());
        assertEquals(2, modal.modal().getComponents().size());
        assertEquals(MenuIds.FORM_MODAL, MenuIds.action(modal.modal().getId()));
    }

    @Test
    void runsTheCallAsSoonAsTheFormIsComplete() {
        Navigator.Panel form = formPanel();
        Navigator.Panel modal = nav.handle(
            Fakes.button(form.view(), MenuIds.OPEN).getCustomId(), List.of(), player);

        Map<String, String> answers = new LinkedHashMap<>();
        answers.put("skill", "ath");
        answers.put("advantage", Modals.TRUE);
        Navigator.Panel after = nav.submit(new TestBotModalInteraction(
            modal.modal().getId(), answers, "u1", "g1", false), player);

        // The last answer completed the call, so no screen repeats the values back and
        // asks for one more click.
        assertTrue(after.isRun());
        assertEquals("ath", after.state().param("skill"));
        assertEquals(Modals.TRUE, after.state().param("advantage"));
    }

    @Test
    void keepsTheFormOnTheScreenWhileAValueIsStillMissing() {
        Navigator.Panel form = formPanel();
        Navigator.Panel modal = nav.handle(
            Fakes.button(form.view(), MenuIds.OPEN).getCustomId(), List.of(), player);

        // "skill" is the required value, and the user answered only the optional one.
        Navigator.Panel after = nav.submit(new TestBotModalInteraction(
            modal.modal().getId(), Map.of("advantage", Modals.TRUE), "u1", "g1", false), player);

        assertFalse(after.isRun());
        assertTrue(after.view().toPlainText().contains("Still needed"));
        assertTrue(Fakes.has(after.view(), MenuIds.EDIT));
    }

    @Test
    void aFormSubmitOnAPanelThatTheStoreLostGetsTheLandingScreenWithANotice() {
        Navigator.Panel form = formPanel();
        Navigator.Panel modal = nav.handle(
            Fakes.button(form.view(), MenuIds.OPEN).getCustomId(), List.of(), player);
        cache.clear();

        Navigator.Panel after = nav.submit(new TestBotModalInteraction(
            modal.modal().getId(), Map.of("skill", "ath"), "u1", "g1", false), player);

        // The typed values are gone with the state, thus the user must get a message.
        assertFalse(after.isRun());
        assertEquals(MenuStep.HUB, after.state().step());
        assertTrue(after.view().toPlainText().contains("That panel expired"));
    }

    @Test
    void opensTheModalAtOnceForAnActionThatOneModalCompletes() {
        Navigator.Panel landing = nav.open(MenuHub.SHEET, player);
        Navigator.Panel group = nav.handle(idOf(landing.view(), MenuIds.GROUP), List.of("Checks"), player);
        String select = idOf(group.view(), MenuIds.CAPABILITY);

        Navigator.Panel modal = nav.handle(select, List.of("skill_check"), player);

        assertTrue(MenuIds.mayOpenModal(select));
        assertEquals(Navigator.Kind.MODAL, modal.kind());
        assertEquals(MenuIds.FORM_MODAL, MenuIds.action(modal.modal().getId()));
        assertEquals("skill_check", modal.state().capabilityId());
    }

    @Test
    void drawsThePickerFirstForAnActionWithAPicker() {
        assertEquals(Navigator.Kind.PANEL, pickPanel().kind());
        assertEquals(MenuStep.PICK, pickPanel().state().step());
    }

    @Test
    void runsAnActionWithNoInputFromTheGroupSelect() {
        Navigator.Panel landing = nav.open(MenuHub.SHEET, player);
        Navigator.Panel group = nav.handle(idOf(landing.view(), MenuIds.GROUP), List.of("Checks"), player);

        Navigator.Panel run = nav.handle(idOf(group.view(), MenuIds.CAPABILITY),
            List.of("ability_save"), player);

        assertTrue(run.isRun());
        assertEquals("ability_save", run.state().capabilityId());
    }

    @Test
    void offersTheRunControlAtOnceOnTheFormOfAnActionWithNoInput() {
        Navigator.Panel landing = nav.open(MenuHub.SHEET, player);
        Navigator.Panel group = nav.handle(idOf(landing.view(), MenuIds.GROUP), List.of("Checks"), player);
        Navigator.Panel form = nav.render(group.state().toCapability("ability_save", group.token()), player);

        assertTrue(Fakes.has(form.view(), MenuIds.RUN));
        assertFalse(Fakes.has(form.view(), MenuIds.OPEN));
        assertTrue(form.view().toPlainText().contains("needs no input"));
    }

    @Test
    void collectsSeveralPicksAcrossThePagesOfALongList() {
        catalog.add(cap("target", "Target tokens", "Items", AccessLevel.PLAYER),
            new FormPlan("target", "Target tokens",
                List.of(ParamField.pickMany("uuids", "Tokens", "scene.tokens"))));
        catalog.feed("scene.tokens", Fakes.items("Token", 30));
        Navigator.Panel pick = nav.pick("target", "uuids", player);

        StringSelectMenu select = Fakes.select(pick.view(), MenuIds.PICK_SOME);
        assertEquals(25, select.getOptions().size());
        assertEquals(0, select.getMinValues());
        assertEquals(25, select.getMaxValues());
        assertTrue(Fakes.button(pick.view(), MenuIds.DONE).isDisabled());
        assertFalse(Fakes.has(pick.view(), MenuIds.TYPE));

        Navigator.Panel two = nav.handle(select.getCustomId(), List.of("Token-1", "Token-2"), player);
        assertTrue(two.view().toPlainText().contains("Chosen (2): Token 1, Token 2"));
        Navigator.Panel next = nav.handle(Fakes.button(two.view(), MenuIds.NEXT).getCustomId(),
            List.of(), player);
        Navigator.Panel three = nav.handle(Fakes.select(next.view(), MenuIds.PICK_SOME).getCustomId(),
            List.of("Token-27"), player);
        assertTrue(three.view().toPlainText().contains("Chosen (3)"));

        Navigator.Panel done = nav.handle(Fakes.button(three.view(), MenuIds.DONE).getCustomId(),
            List.of(), player);
        assertTrue(done.isRun());
        assertEquals("[\"Token-1\",\"Token-2\",\"Token-27\"]", done.state().param("uuids"));
    }

    @Test
    void clearsThePicksOfOnePageAndKeepsTheOthers() {
        catalog.add(cap("target", "Target tokens", "Items", AccessLevel.PLAYER),
            new FormPlan("target", "Target tokens",
                List.of(ParamField.pickMany("uuids", "Tokens", "scene.tokens"))));
        catalog.feed("scene.tokens", Fakes.items("Token", 30));
        Navigator.Panel pick = nav.pick("target", "uuids", player);
        Navigator.Panel first = nav.handle(Fakes.select(pick.view(), MenuIds.PICK_SOME).getCustomId(),
            List.of("Token-1"), player);
        Navigator.Panel next = nav.handle(Fakes.button(first.view(), MenuIds.NEXT).getCustomId(),
            List.of(), player);
        Navigator.Panel second = nav.handle(Fakes.select(next.view(), MenuIds.PICK_SOME).getCustomId(),
            List.of("Token-26"), player);

        Navigator.Panel cleared = nav.handle(Fakes.select(second.view(), MenuIds.PICK_SOME).getCustomId(),
            List.of(), player);

        assertEquals("[\"Token-1\"]", cleared.state().param("uuids"));
    }

    @Test
    void saysThatAnEmptyListHasNothingToPickAndOffersNoTextInput() {
        catalog.add(cap("target", "Target tokens", "Items", AccessLevel.PLAYER),
            new FormPlan("target", "Target tokens",
                List.of(ParamField.pickMany("uuids", "Tokens", "scene.tokens"))));
        Navigator.Panel landing = nav.open(MenuHub.SHEET, player);
        Navigator.Panel group = nav.handle(idOf(landing.view(), MenuIds.GROUP), List.of("Items"), player);

        Navigator.Panel empty = nav.handle(idOf(group.view(), MenuIds.CAPABILITY), List.of("target"), player);

        assertEquals(Navigator.Kind.PANEL, empty.kind());
        assertTrue(empty.view().toPlainText().contains("No tokens are available right now."));
        assertFalse(Fakes.has(empty.view(), MenuIds.TYPE));
        assertFalse(Fakes.has(empty.view(), MenuIds.PICK_SOME));
        assertFalse(Fakes.has(empty.view(), MenuIds.RUN));
    }

    @Test
    void asksForAConfirmationOnADestructiveAction() {
        Navigator.Panel landing = nav.open(MenuHub.SHEET, gm);
        Navigator.Panel group = nav.handle(idOf(landing.view(), MenuIds.GROUP), List.of("Danger"), gm);
        Navigator.Panel form = nav.handle(idOf(group.view(), MenuIds.CAPABILITY),
            List.of("kill_actor"), gm);

        Button run = Fakes.button(form.view(), MenuIds.RUN);
        assertEquals(ButtonStyle.DANGER, run.getStyle());
        assertEquals("Confirm and run", run.getLabel());
        assertTrue(form.view().toPlainText().contains("cannot be undone"));
    }

    @Test
    void sendsAPickerParameterThroughThePagedPickerFirst() {
        Navigator.Panel landing = nav.open(MenuHub.SHEET, player);
        Navigator.Panel group = nav.handle(idOf(landing.view(), MenuIds.GROUP), List.of("Items"), player);
        Navigator.Panel pick = nav.handle(idOf(group.view(), MenuIds.CAPABILITY),
            List.of("use_item"), player);

        assertEquals(MenuStep.PICK, pick.state().step());
        assertEquals(25, Fakes.select(pick.view(), MenuIds.PICK).getOptions().size());
        assertTrue(pick.view().toPlainText().contains("of 113"));

        Navigator.Panel chosen = nav.handle(
            Fakes.select(pick.view(), MenuIds.PICK).getCustomId(), List.of("Item-42"), player);
        assertEquals(MenuStep.FORM, chosen.state().step());
        assertEquals("Item-42", chosen.state().param("itemUuid"));
        // The picker filled the only value, so the call runs on the choice itself.
        assertTrue(chosen.isRun());
    }

    @Test
    void backOnThePickerOfAGroupRowGoesToTheActionList() {
        Navigator.Panel pick = pickPanel();
        assertEquals(MenuStep.PICK, pick.state().step());

        Navigator.Panel back = nav.handle(
            Fakes.button(pick.view(), MenuIds.BACK).getCustomId(), List.of(), player);

        assertEquals(MenuStep.CAPABILITY, back.state().step());
        assertEquals("Items", back.state().group());
    }

    @Test
    void aFormThatOpensItsPickerStoresOnlyThePicker() {
        int before = cache.size();

        Navigator.Panel pick = nav.start("use_item", player);

        assertEquals(MenuStep.PICK, pick.state().step());
        assertEquals(before + 1, cache.size(), "no control carries the token of the form, thus the form needs none");
    }

    @Test
    void backOnThePickerOfAQuickActionButtonGoesToTheLandingScreen() {
        catalog.markQuick("use_item");
        Navigator.Panel landing = nav.open(MenuHub.SHEET, player);
        Button button = Fakes.buttons(landing.view()).stream()
            .filter(b -> MenuIds.QUICK.equals(MenuIds.action(b.getCustomId())))
            .findFirst().orElseThrow();
        Navigator.Panel pick = nav.handle(button.getCustomId(), List.of(), player);
        assertEquals(MenuStep.PICK, pick.state().step());

        Navigator.Panel back = nav.handle(
            Fakes.button(pick.view(), MenuIds.BACK).getCustomId(), List.of(), player);

        assertEquals(MenuStep.HUB, back.state().step());
        assertNull(back.state().capabilityId());
    }

    /** An action with two required lists, as Measure a distance has. */
    private void addTwoLists() {
        catalog.add(cap("measure", "Measure a distance", "Items", AccessLevel.PLAYER),
            new FormPlan("measure", "Measure a distance",
                List.of(ParamField.pick("from", "From", true, "actor.items"),
                        ParamField.pick("to", "To", true, "actor.items"))));
    }

    private Navigator.Panel secondPicker(Navigator.Panel first) {
        assertEquals("from", first.state().pick());
        Navigator.Panel second = nav.handle(
            Fakes.select(first.view(), MenuIds.PICK).getCustomId(), List.of("Item-3"), player);
        assertEquals("to", second.state().pick());
        return second;
    }

    @Test
    void backOnTheSecondPickerOfAnActionShowsTheFirstPickerAndKeepsItsValue() {
        addTwoLists();
        Navigator.Panel group = nav.handle(idOf(nav.open(MenuHub.SHEET, player).view(), MenuIds.GROUP),
            List.of("Items"), player);
        Navigator.Panel second = secondPicker(nav.handle(
            idOf(group.view(), MenuIds.CAPABILITY), List.of("measure"), player));

        Navigator.Panel first = nav.handle(
            Fakes.button(second.view(), MenuIds.BACK).getCustomId(), List.of(), player);

        assertEquals(MenuStep.PICK, first.state().step());
        assertEquals("from", first.state().pick());
        assertEquals("Item-3", first.state().param("from"));

        // A new first pick replaces the old one, and the second list follows again.
        Navigator.Panel again = nav.handle(
            Fakes.select(first.view(), MenuIds.PICK).getCustomId(), List.of("Item-7"), player);
        assertEquals("to", again.state().pick());
        assertEquals("Item-7", again.state().param("from"));

        // Back on the first picker still leaves the action.
        Navigator.Panel list = nav.handle(
            Fakes.button(first.view(), MenuIds.BACK).getCustomId(), List.of(), player);
        assertEquals(MenuStep.CAPABILITY, list.state().step());
        assertEquals("Items", list.state().group());
    }

    @Test
    void backOnTheSecondPickerOfACommandShowsTheFirstPicker() {
        addTwoLists();
        Navigator.Panel second = secondPicker(nav.start("measure", player));

        Navigator.Panel first = nav.handle(
            Fakes.button(second.view(), MenuIds.BACK).getCustomId(), List.of(), player);

        assertEquals(MenuStep.PICK, first.state().step());
        assertEquals("from", first.state().pick());
        Navigator.Panel landing = nav.handle(
            Fakes.button(first.view(), MenuIds.BACK).getCustomId(), List.of(), player);
        assertEquals(MenuStep.HUB, landing.state().step());
    }

    /** The screens that Back shows from a panel, one after the other, up to the landing screen. */
    private List<String> backChain(Navigator.Panel from) {
        List<String> chain = new ArrayList<>();
        Navigator.Panel up = from;
        for (int i = 0; i < 12 && Fakes.has(up.view(), MenuIds.BACK); i++) {
            up = nav.handle(Fakes.button(up.view(), MenuIds.BACK).getCustomId(), List.of(), player);
            chain.add(up.state().step() == MenuStep.PICK ? "PICK " + up.state().pick() : up.state().step().name());
        }
        return chain;
    }

    private Navigator.Panel openLists(String id, String... picks) {
        List<ParamField> fields = new ArrayList<>();
        for (String pick : picks) {
            fields.add(ParamField.pick(pick, pick.toUpperCase(), true, "actor.items"));
        }
        fields.add(ParamField.text("note", "Note", true));
        catalog.add(cap(id, "Some lists", "Items", AccessLevel.PLAYER), new FormPlan(id, "Some lists", fields));
        Navigator.Panel group = nav.handle(idOf(nav.open(MenuHub.SHEET, player).view(), MenuIds.GROUP),
            List.of("Items"), player);
        return nav.handle(idOf(group.view(), MenuIds.CAPABILITY), List.of(id), player);
    }

    private Navigator.Panel pickRow(Navigator.Panel picker, String row) {
        return nav.handle(Fakes.select(picker.view(), MenuIds.PICK).getCustomId(), List.of(row), player);
    }

    @Test
    void backOnTheThirdPickerShowsEachEarlierPickerOneTime() {
        Navigator.Panel third = pickRow(pickRow(openLists("three", "a", "b", "c"), "Item-1"), "Item-2");
        assertEquals("c", third.state().pick());

        assertEquals(List.of("PICK b", "PICK a", "CAPABILITY", "HUB"), backChain(third));
    }

    @Test
    void backOnTheFormScreenAfterTwoPickersLeavesTheAction() {
        Navigator.Panel form = pickRow(pickRow(openLists("two", "a", "b"), "Item-1"), "Item-2");
        Navigator.Panel screen = form.isModal() ? nav.render(form.state(), player) : form;
        assertEquals(MenuStep.FORM, screen.state().step());

        assertEquals(List.of("CAPABILITY", "HUB"), backChain(screen));
    }

    @Test
    void aHubControlOpensThePickerOfOneParameterAndBackGoesToTheHub() {
        Navigator.Panel pick = nav.pick("use_item", "itemUuid", player);

        assertEquals(MenuStep.PICK, pick.state().step());
        assertTrue(Fakes.has(pick.view(), MenuIds.SEARCH));
        Navigator.Panel chosen = nav.handle(
            Fakes.select(pick.view(), MenuIds.PICK).getCustomId(), List.of("Item-42"), player);
        assertTrue(chosen.isRun());
        assertEquals("Item-42", chosen.state().param("itemUuid"));

        Navigator.Panel back = nav.handle(
            Fakes.button(pick.view(), MenuIds.BACK).getCustomId(), List.of(), player);
        assertEquals(MenuStep.HUB, back.state().step());
    }

    @Test
    void pagesThePickerWithoutLosingTheChoiceSoFar() {
        Navigator.Panel pick = pickPanel();

        Navigator.Panel second = nav.handle(
            Fakes.button(pick.view(), MenuIds.NEXT).getCustomId(), List.of(), player);

        assertEquals(1, second.state().page());
        assertTrue(second.view().toPlainText().contains("Page 2 of 5"));
    }

    @Test
    void filtersThePickerFromTheSearchModal() {
        Navigator.Panel pick = pickPanel();
        Navigator.Panel searchModal = nav.handle(
            Fakes.button(pick.view(), MenuIds.SEARCH).getCustomId(), List.of(), player);

        assertTrue(searchModal.isModal());

        Navigator.Panel filtered = nav.submit(new TestBotModalInteraction(
            searchModal.modal().getId(), Map.of(MenuIds.SEARCH_FIELD, "Item 11"),
            "u1", "g1", false), player);

        assertEquals("Item 11", filtered.state().search());
        assertTrue(filtered.view().toPlainText().contains("for `Item 11`"));
    }

    @Test
    void reopensTheLandingScreenWhenTheStateCacheLostThePanel() {
        Navigator.Panel form = formPanel();
        String openId = Fakes.button(form.view(), MenuIds.OPEN).getCustomId();
        cache.clear();

        Navigator.Panel rebuilt = nav.handle(openId, List.of(), player);

        assertEquals(Navigator.Kind.PANEL, rebuilt.kind());
        assertEquals(MenuStep.HUB, rebuilt.state().step());
        assertTrue(rebuilt.view().toPlainText().contains("/sheet"));
        assertTrue(Fakes.has(rebuilt.view(), MenuIds.GROUP));
    }

    @Test
    void reportsAnUnreadableTokenAsExpiredAndNamesNoPanel() {
        Navigator.Panel panel = nav.handle("menu:open:~QQdeadbeef", List.of(), player);

        assertTrue(panel.isExpired());
        assertNull(panel.state());
        assertTrue(panel.view().toPlainText().contains("Panel expired"));
    }

    @Test
    void refusesATokenThatBelongsToAnotherUser() {
        Navigator.Panel form = formPanel();
        String openId = Fakes.button(form.view(), MenuIds.OPEN).getCustomId();

        Navigator.Panel other = nav.handle(openId, List.of(),
            new MenuContext("g1", "intruder", "f9", false, "dnd5e", Set.of("dnd5e:read")));

        assertEquals(MenuStep.HUB, other.state().step());
        assertNull(other.state().capabilityId());
    }

    @Test
    void closesThePanelOnTheCloseControl() {
        Navigator.Panel landing = nav.open(MenuHub.SHEET, player);

        Navigator.Panel closed = nav.handle(
            Fakes.button(landing.view(), MenuIds.CLOSE).getCustomId(), List.of(), player);

        assertEquals(Navigator.Kind.CLOSED, closed.kind());
        assertNotNull(closed.view());
    }

    @Test
    void pagesAHubThatCarriesMoreGroupsThanASelectHolds() {
        Fakes.Catalog many = new Fakes.Catalog();
        for (int i = 1; i <= 30; i++) {
            many.add(new CapabilityView("cap" + i, "Action " + i, MenuHub.WORLD, "Group " + i,
                AccessLevel.PLAYER, null, RenderKind.RAW, null, ""), FormPlan.empty("cap" + i, "x"));
        }
        Navigator wide = new Navigator(cache, many);

        Navigator.Panel landing = wide.open(MenuHub.WORLD, player);

        assertEquals(25, Fakes.select(landing.view(), MenuIds.GROUP).getOptions().size());
        assertTrue(landing.view().toPlainText().contains("Page 1 of 2"));
        assertTrue(Fakes.has(landing.view(), MenuIds.NEXT));
    }

    @Test
    void keepsEveryComponentIdInsideTheDiscordLimit() {
        Navigator.Panel form = formPanel();

        for (Button b : Fakes.buttons(form.view())) {
            assertTrue(b.getCustomId().length() <= MenuIds.MAX_LENGTH, b.getCustomId());
        }
        for (StringSelectMenu s : Fakes.selects(form.view())) {
            assertTrue(s.getCustomId().length() <= MenuIds.MAX_LENGTH, s.getCustomId());
        }
    }

    @Test
    void checksTheAccessLevelAgainWhenTheRunControlComesBack() {
        Navigator.Panel landing = nav.open(MenuHub.SHEET, gm);
        Navigator.Panel group = nav.handle(idOf(landing.view(), MenuIds.GROUP), List.of("Danger"), gm);
        Navigator.Panel form = nav.handle(idOf(group.view(), MenuIds.CAPABILITY),
            List.of("kill_actor"), gm);
        String runId = Fakes.button(form.view(), MenuIds.RUN).getCustomId();

        MenuContext demoted = new MenuContext("g1", "u2", "f2", false, "dnd5e", Set.of("dnd5e:read"));
        Navigator.Panel replay = nav.handle(runId, List.of(), demoted);

        assertFalse(replay.isRun());
        assertEquals(MenuStep.HUB, replay.state().step());
        assertTrue(replay.view().toPlainText().contains("no longer open to you"));
    }

    @Test
    void refusesToRunAnIncompleteForm() {
        Navigator.Panel form = formPanel();
        MenuState state = form.state();
        String token = cache.put("u1", "g1", state);

        Navigator.Panel replay = nav.handle(MenuIds.of(MenuIds.RUN, token), List.of(), player);

        assertFalse(replay.isRun());
        assertTrue(replay.view().toPlainText().contains("Skill is a required value"));
    }

    @Test
    void answersAPickerChoiceFromAScreenThatFillsNoField() {
        Navigator.Panel form = formPanel();

        Navigator.Panel answer = nav.handle(MenuIds.of(MenuIds.PICK, form.token()),
            List.of("Item-42"), player);

        assertEquals(Navigator.Kind.PANEL, answer.kind());
        assertTrue(answer.view().toPlainText().contains("older panel"));
        assertTrue(answer.state().params().isEmpty());
    }

    @Test
    void answersATypeControlFromAScreenThatFillsNoField() {
        Navigator.Panel form = formPanel();

        Navigator.Panel answer = nav.handle(MenuIds.of(MenuIds.TYPE, form.token()), List.of(), player);

        assertFalse(answer.isModal());
        assertTrue(answer.view().toPlainText().contains("older panel"));
    }

    @Test
    void keepsTheOrderOfTheCollectedValuesAndDropsANullValue() {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("zeta", "1");
        values.put("alpha", "2");
        values.put("empty", null);
        values.put("mid", "3");

        MenuState state = new MenuState(MenuStep.FORM, MenuHub.SHEET, null, null, values,
            0, null, 0, null, null);

        assertEquals(List.of("zeta", "alpha", "mid"), List.copyOf(state.params().keySet()));
        assertEquals(List.of("zeta", "alpha", "mid", "beta"),
            List.copyOf(state.withParam("beta", "4").params().keySet()));
    }

    /**
     * The form screen of Skill check. The group select opens its modal at once, thus the
     * screen comes from the state that Back and an incomplete answer draw.
     */
    private Navigator.Panel formPanel() {
        Navigator.Panel landing = nav.open(MenuHub.SHEET, player);
        Navigator.Panel group = nav.handle(idOf(landing.view(), MenuIds.GROUP), List.of("Checks"), player);
        return nav.render(group.state().toCapability("skill_check", group.token()), player);
    }

    private Navigator.Panel pickPanel() {
        Navigator.Panel landing = nav.open(MenuHub.SHEET, player);
        Navigator.Panel group = nav.handle(idOf(landing.view(), MenuIds.GROUP), List.of("Items"), player);
        return nav.handle(idOf(group.view(), MenuIds.CAPABILITY), List.of("use_item"), player);
    }

    // ------------------------------------------------- quick action buttons

    @Test
    void drawsAQuickActionButtonForAMarkedCapability() {
        catalog.markQuick("ability_save").markQuick("skill_check");
        Navigator.Panel panel = nav.open(MenuHub.SHEET, player);

        List<Button> quick = Fakes.buttons(panel.view()).stream()
            .filter(b -> MenuIds.QUICK.equals(MenuIds.action(b.getCustomId()))).toList();
        assertEquals(List.of("Ability save", "Skill check"),
            quick.stream().map(Button::getLabel).toList());
        // The button carries its own capability id, so a list that changes between the
        // draw and the click can never move a button onto another action.
        assertEquals("ability_save", MenuIds.tail(quick.get(0).getCustomId()));
        assertEquals(panel.token(), MenuIds.token(quick.get(0).getCustomId()));
        // The group select stays, because it reaches every action and the buttons do not.
        assertNotNull(Fakes.select(panel.view(), MenuIds.GROUP));
    }

    @Test
    void hidesAQuickActionButtonTheReaderMayNotRun() {
        catalog.markQuick("kill_actor").markQuick("ability_save");

        List<String> asPlayer = Fakes.buttons(nav.open(MenuHub.SHEET, player).view()).stream()
            .filter(b -> MenuIds.QUICK.equals(MenuIds.action(b.getCustomId())))
            .map(b -> MenuIds.tail(b.getCustomId())).toList();
        List<String> asGm = Fakes.buttons(nav.open(MenuHub.SHEET, gm).view()).stream()
            .filter(b -> MenuIds.QUICK.equals(MenuIds.action(b.getCustomId())))
            .map(b -> MenuIds.tail(b.getCustomId())).toList();

        assertEquals(List.of("ability_save"), asPlayer, "a player reads no destructive button");
        assertEquals(List.of("kill_actor", "ability_save"), asGm);
    }

    @Test
    void aQuickActionButtonRunsTheCapabilityAtOnce() {
        catalog.markQuick("ability_save");
        Navigator.Panel landing = nav.open(MenuHub.SHEET, player);
        Button button = Fakes.buttons(landing.view()).stream()
            .filter(b -> MenuIds.QUICK.equals(MenuIds.action(b.getCustomId())))
            .findFirst().orElseThrow();

        Navigator.Panel panel = nav.handle(button.getCustomId(), List.of(), player);

        assertEquals(Navigator.Kind.RUN, panel.kind(), "a capability with no input runs");
        assertEquals("ability_save", panel.state().capabilityId());
    }

    @Test
    void aQuickActionButtonOpensThePickerOfItsCapability() {
        catalog.markQuick("use_item");
        Navigator.Panel landing = nav.open(MenuHub.SHEET, player);
        Button button = Fakes.buttons(landing.view()).stream()
            .filter(b -> MenuIds.QUICK.equals(MenuIds.action(b.getCustomId())))
            .findFirst().orElseThrow();

        Navigator.Panel panel = nav.handle(button.getCustomId(), List.of(), player);

        assertEquals(Navigator.Kind.PANEL, panel.kind());
        assertEquals(MenuStep.PICK, panel.state().step());
        assertNotNull(Fakes.select(panel.view(), MenuIds.PICK));
        assertTrue(Fakes.has(panel.view(), MenuIds.BACK), "Back returns to the landing screen");
    }

    @Test
    void aQuickActionButtonCannotReachAnActionTheReaderLost() {
        catalog.markQuick("kill_actor");
        Navigator.Panel landing = nav.open(MenuHub.SHEET, gm);
        Button button = Fakes.buttons(landing.view()).stream()
            .filter(b -> MenuIds.QUICK.equals(MenuIds.action(b.getCustomId())))
            .findFirst().orElseThrow();

        // The same id, replayed by a reader who is not a GM.
        Navigator.Panel panel = nav.handle(button.getCustomId(), List.of(), player);

        assertEquals(Navigator.Kind.PANEL, panel.kind());
        assertEquals(MenuStep.HUB, panel.state().step(), "the reader lands back on the hub");
        assertNull(panel.state().capabilityId());
    }

    // ------------------------------------------------------ nothing to show

    @Test
    void aHubWithNoActionForThisReaderDrawsNoEmptySelect() {
        Fakes.Catalog empty = new Fakes.Catalog();
        empty.add(cap("kill_actor", "Kill actor", "Danger", AccessLevel.DESTRUCTIVE),
            FormPlan.empty("kill_actor", "Kill actor"));
        Navigator only = new Navigator(cache, empty);

        Navigator.Panel panel = only.open(MenuHub.SHEET, player);

        assertEquals(List.of(), Fakes.selects(panel.view()),
            "a select with no option is a control that cannot work");
        assertTrue(Fakes.has(panel.view(), MenuIds.CLOSE));
    }

    @Test
    void aHubWithABlockAndNoOtherActionDrawsTheBlockAndClose() {
        Navigator.LandingSource block = (hub, ctx) -> Navigator.LandingSource.Lead.of(
            List.of(TextDisplay.of("### Chat"), ActionRow.of(Button.primary("chat:send", "Send"))));
        Navigator withBlock = new Navigator(cache, new Fakes.Catalog(), block);

        Navigator.Panel panel = withBlock.open(MenuHub.CHAT, player);

        assertEquals(List.of(), Fakes.selects(panel.view()));
        assertTrue(Fakes.buttons(panel.view()).stream().anyMatch(b -> "chat:send".equals(b.getCustomId())));
        assertTrue(Fakes.has(panel.view(), MenuIds.CLOSE));
        assertFalse(panel.view().toPlainText().contains("No other action"),
            "the block is the panel, thus no line stands in for the missing select");
    }

    @Test
    void aFailureBlockStandsAloneWithClose() {
        catalog.markQuick("skill_check");
        Navigator.LandingSource failure = (hub, ctx) -> Navigator.LandingSource.Lead.alone(
            List.of(TextDisplay.of("### Foundry is not reachable")), null);
        Navigator failed = new Navigator(cache, catalog, failure);

        Navigator.Panel panel = failed.open(MenuHub.SHEET, player);

        assertTrue(panel.view().toPlainText().contains("Foundry is not reachable"));
        assertEquals(List.of(), Fakes.selects(panel.view()),
            "each action would fail in the same way, thus the panel offers none");
        assertEquals(1, Fakes.buttons(panel.view()).size(), "only Close stays");
        assertTrue(Fakes.has(panel.view(), MenuIds.CLOSE));
    }

    @Test
    void aGroupWithNoActionForThisReaderNeverAppears() {
        // The Danger group holds one destructive action, so a player must not read it.
        assertEquals(List.of("Checks", "Items"), catalog.groups(MenuHub.SHEET, player));
        assertEquals(List.of("Checks", "Danger", "Items"), catalog.groups(MenuHub.SHEET, gm));
    }

    @Test
    void aClickOnALowerScreenThatTheStoreLostOpensNoModal() {
        String form = cache.put(player.discordUserId(), player.guildId(),
            MenuState.landing(MenuHub.SHEET).toCapability("skill_check", null));
        String list = cache.put(player.discordUserId(), player.guildId(),
            MenuState.landing(MenuHub.SHEET).toGroup("Checks", null));
        String landing = nav.open(MenuHub.SHEET, player).token();
        catalog.markQuick("skill_check");
        assertTrue(nav.mayOpenModal(MenuIds.of(MenuIds.OPEN, form), List.of(), player));
        assertTrue(nav.mayOpenModal(MenuIds.of(MenuIds.CAPABILITY, list), List.of("skill_check"), player));

        cache.clear();

        // The answer is the landing screen with a notice, and that screen can read the relay.
        assertFalse(nav.mayOpenModal(MenuIds.of(MenuIds.OPEN, form), List.of(), player));
        assertFalse(nav.mayOpenModal(MenuIds.of(MenuIds.SEARCH, form), List.of(), player));
        assertFalse(nav.mayOpenModal(MenuIds.of(MenuIds.CAPABILITY, list), List.of("skill_check"), player));
        assertEquals(MenuStep.HUB, nav.handle(MenuIds.of(MenuIds.OPEN, form), List.of(), player).state().step());
        // A lost landing screen is the same screen again, thus its quick button still opens the form.
        assertTrue(nav.mayOpenModal(MenuIds.withTail(MenuIds.QUICK, landing, "skill_check"), List.of(), player));
    }

    @Test
    void decidesModalOrPanelBeforeItReadsAPlan() {
        catalog.markQuick("use_item").markQuick("skill_check").markQuick("ability_save");
        Navigator.Panel landing = nav.open(MenuHub.SHEET, player);
        String token = landing.token();
        int before = catalog.planCalls;

        assertFalse(nav.mayOpenModal(MenuIds.withTail(MenuIds.QUICK, token, "use_item"), List.of(), player),
            "a picker draws a panel");
        assertFalse(nav.mayOpenModal(MenuIds.withTail(MenuIds.QUICK, token, "ability_save"), List.of(), player),
            "an action with no input runs");
        assertFalse(nav.mayOpenModal(MenuIds.withTail(MenuIds.QUICK, token, "kill_actor"), List.of(), gm),
            "a destructive action draws its confirm screen");
        assertFalse(nav.mayOpenModal(MenuIds.withTail(MenuIds.QUICK, token, "kill_actor"), List.of(), player),
            "an action that the reader cannot see opens nothing");
        assertTrue(nav.mayOpenModal(MenuIds.withTail(MenuIds.QUICK, token, "skill_check"), List.of(), player));
        assertFalse(nav.mayOpenModal(MenuIds.of(MenuIds.CAPABILITY, token), List.of("use_item"), player));
        assertTrue(nav.mayOpenModal(MenuIds.of(MenuIds.CAPABILITY, token), List.of("skill_check"), player));
        assertFalse(nav.mayOpenModal(MenuIds.of(MenuIds.CAPABILITY, token), List.of(), player));
        assertTrue(nav.mayOpenModal(MenuIds.of(MenuIds.OPEN, token), List.of(), player));
        assertFalse(nav.mayOpenModal(MenuIds.of(MenuIds.BACK, token), List.of(), player));
        assertEquals(before, catalog.planCalls, "the decision must not build a plan, which reads the relay");
    }

    @Test
    void theTypeControlOpensItsModalAndReadsNoPlan() {
        Navigator.Panel pick = pickPanel();
        int before = catalog.planCalls;

        Navigator.Panel answer = nav.handle(Fakes.button(pick.view(), MenuIds.TYPE).getCustomId(),
            List.of(), player);

        assertTrue(answer.isModal());
        assertEquals(MenuIds.TYPE_MODAL, MenuIds.action(answer.modal().getId()));
        assertEquals(before, catalog.planCalls, "the answer comes before the acknowledgement");
    }

    @Test
    void aClickOnALandingScreenThatWasIdleForLongerThanTheStoreHoldsItStillWorks() {
        AtomicLong now = new AtomicLong(1_000_000L);
        Navigator idle = new Navigator(new MenuStateCache(200, Duration.ofMinutes(30), now::get), catalog);
        catalog.markQuick("ability_save");
        Navigator.Panel landing = idle.open(MenuHub.SHEET, player);
        String quick = Fakes.button(landing.view(), MenuIds.QUICK).getCustomId();
        String groups = idOf(landing.view(), MenuIds.GROUP);
        String close = Fakes.button(landing.view(), MenuIds.CLOSE).getCustomId();
        now.addAndGet(Duration.ofMinutes(31).toMillis());

        Navigator.Panel ran = idle.handle(quick, List.of(), player);
        assertEquals(Navigator.Kind.RUN, ran.kind(), "the first click must not be lost");
        assertEquals("ability_save", ran.state().capabilityId());

        Navigator.Panel group = idle.handle(groups, List.of("Checks"), player);
        assertEquals(MenuStep.CAPABILITY, group.state().step());
        assertFalse(group.view().toPlainText().contains("expired"));

        Navigator.Panel back = idle.handle(Fakes.button(group.view(), MenuIds.BACK).getCustomId(),
            List.of(), player);
        assertEquals(MenuStep.HUB, back.state().step());
        assertFalse(back.view().toPlainText().contains("expired"), "Back goes to a stored landing screen");

        assertEquals(Navigator.Kind.CLOSED, idle.handle(close, List.of(), player).kind());
    }

    @Test
    void aClickOnALostScreenBelowTheLandingScreenOpensTheTopWithANotice() {
        Navigator.Panel landing = nav.open(MenuHub.SHEET, player);
        Navigator.Panel group = nav.handle(idOf(landing.view(), MenuIds.GROUP), List.of("Checks"), player);
        String select = idOf(group.view(), MenuIds.CAPABILITY);
        cache.clear();

        Navigator.Panel rebuilt = nav.handle(select, List.of("ability_save"), player);

        assertEquals(Navigator.Kind.PANEL, rebuilt.kind(), "a lost group screen must not run the action");
        assertEquals(MenuStep.HUB, rebuilt.state().step());
        assertTrue(rebuilt.view().toPlainText().contains("That panel expired"));
    }

    /** An action with seven text fields, thus a form of two modal steps. */
    private Navigator.Panel openTwoStepForm() {
        List<ParamField> fields = new ArrayList<>();
        for (int i = 1; i <= 7; i++) {
            fields.add(ParamField.text("text" + i, "Text " + i, i == 7));
        }
        catalog.add(cap("ask_players", "Ask the players", "Checks", AccessLevel.PLAYER),
            new FormPlan("ask_players", "Ask the players", fields));
        Navigator.Panel landing = nav.open(MenuHub.SHEET, player);
        Navigator.Panel group = nav.handle(idOf(landing.view(), MenuIds.GROUP), List.of("Checks"), player);
        return nav.handle(idOf(group.view(), MenuIds.CAPABILITY), List.of("ask_players"), player);
    }

    @Test
    void drawsTheFormScreenWithAValueAsLongAsAModalInputTakes() {
        Navigator.Panel modal = openTwoStepForm();
        assertTrue(modal.isModal());
        Map<String, String> answers = new LinkedHashMap<>();
        for (int i = 1; i <= 5; i++) {
            answers.put("text" + i, "x".repeat(3990));
        }

        Navigator.Panel form = nav.submit(new TestBotModalInteraction(
            modal.modal().getId(), answers, "u1", "g1", false), player);

        assertEquals(Navigator.Kind.PANEL, form.kind());
        assertTrue(form.view().toPlainText().contains("x".repeat(299) + "…"));
        assertFalse(form.view().toPlainText().contains("x".repeat(301)));
        assertEquals(3990, form.state().param("text1").length(), "the state keeps the full value");
        assertTrue(Fakes.has(form.view(), MenuIds.OPEN), "the second step stays in reach");
    }

    @Test
    void drawsTheFormScreenWhenTheProblemsRepeatALongValue() {
        catalog.add(cap("set_numbers", "Set numbers", "Checks", AccessLevel.PLAYER),
            new FormPlan("set_numbers", "Set numbers", List.of(
                ParamField.number("a", "A", true), ParamField.number("b", "B", true),
                ParamField.number("c", "C", true))));
        Navigator.Panel modal = nav.start("set_numbers", player);
        Map<String, String> answers = new LinkedHashMap<>();
        for (String name : List.of("a", "b", "c")) {
            answers.put(name, "y".repeat(3990));
        }

        Navigator.Panel form = nav.submit(new TestBotModalInteraction(
            modal.modal().getId(), answers, "u1", "g1", false), player);

        assertEquals(Navigator.Kind.PANEL, form.kind());
        assertTrue(form.view().toPlainText().contains("Still needed"));
        assertTrue(Fakes.has(form.view(), MenuIds.EDIT));
    }

    @Test
    void aDestructiveActionWithAListAsksForAConfirmationAfterThePick() {
        catalog.add(cap("delete_scene", "Delete a scene", "Danger", AccessLevel.DESTRUCTIVE),
            new FormPlan("delete_scene", "Delete a scene",
                List.of(ParamField.pick("sceneId", "Scene", true, "actor.items"))));
        Navigator.Panel pick = nav.start("delete_scene", gm);
        assertEquals(MenuStep.PICK, pick.state().step());

        Navigator.Panel confirm = nav.handle(idOf(pick.view(), MenuIds.PICK), List.of("Item-3"), gm);

        assertEquals(Navigator.Kind.PANEL, confirm.kind(), "a delete must not run on the pick of the list");
        assertEquals("Item-3", confirm.state().param("sceneId"));
        assertEquals("Confirm and run", Fakes.button(confirm.view(), MenuIds.RUN).getLabel());
        assertTrue(confirm.view().toPlainText().contains("cannot be undone"));

        Navigator.Panel ran = nav.handle(Fakes.button(confirm.view(), MenuIds.RUN).getCustomId(),
            List.of(), gm);
        assertTrue(ran.isRun());
    }

    @Test
    void dropsAPickThatIsNotOnThePageOfTheSelect() {
        catalog.add(cap("target", "Target tokens", "Items", AccessLevel.PLAYER),
            new FormPlan("target", "Target tokens",
                List.of(ParamField.pickMany("uuids", "Tokens", "scene.tokens"))));
        catalog.feed("scene.tokens", Fakes.items("Token", 30));
        Navigator.Panel pick = nav.pick("target", "uuids", player);
        String select = Fakes.select(pick.view(), MenuIds.PICK_SOME).getCustomId();

        // Token-27 is on the second page, and Scene.x.Token.y is not in the list at all.
        Navigator.Panel picked = nav.handle(select,
            List.of("Token-2", "Token-27", "Scene.x.Token.y"), player);

        assertEquals("[\"Token-2\"]", picked.state().param("uuids"));
    }

    @Test
    void refusesAChangedIdThatNamesAModalFieldAsThePickerField() {
        Navigator.Panel form = formPanel();

        Navigator.Panel chosen = nav.handle(MenuIds.of(MenuIds.CHOOSE, form.token()),
            List.of("advantage"), player);

        assertEquals(MenuStep.FORM, chosen.state().step(), "a modal field opens no picker");
        assertTrue(chosen.view().toPlainText().contains("older panel"));

        // The same state, as a picker state that no screen offers.
        String forged = cache.put("u1", "g1", form.state().toPick("advantage", form.token()));
        Navigator.Panel picked = nav.handle(MenuIds.of(MenuIds.PICK, forged), List.of("maybe; DROP"), player);

        assertFalse(picked.isRun());
        assertNull(picked.state().param("advantage"), "the value must go through the modal");
        assertTrue(picked.view().toPlainText().contains("older panel"));

        Navigator.Panel typed = nav.submit(new TestBotModalInteraction(
            MenuIds.of(MenuIds.TYPE_MODAL, forged), Map.of(MenuIds.SEARCH_FIELD, "maybe"), "u1", "g1", false),
            player);
        assertNull(typed.state().param("advantage"));
    }

    @Test
    void theChangeSelectOfAFormStillOpensThePickerOfAPickerField() {
        catalog.add(cap("cast", "Cast a spell", "Items", AccessLevel.PLAYER),
            new FormPlan("cast", "Cast a spell", List.of(
                ParamField.pick("spell", "Spell", true, "actor.items"),
                ParamField.text("note", "Note", true))));
        Navigator.Panel pick = nav.start("cast", player);
        Navigator.Panel form = nav.handle(idOf(pick.view(), MenuIds.PICK), List.of("Item-1"), player);
        assertEquals(MenuStep.FORM, form.state().step());

        Navigator.Panel again = nav.handle(idOf(form.view(), MenuIds.CHOOSE), List.of("spell"), player);

        assertEquals(MenuStep.PICK, again.state().step());
        assertEquals("spell", again.state().pick());
        assertEquals("Item-1", again.state().param("spell"));
    }

    @Test
    void refusesAPanelOfAnotherGuildOfTheSameUser() {
        Navigator.Panel pick = pickPanel();
        Navigator.Panel form = nav.handle(idOf(pick.view(), MenuIds.PICK), List.of("Item-3"), player);
        assertTrue(form.isRun());
        MenuContext elsewhere = new MenuContext("g2", "u1", "f1", false, "dnd5e", Set.of("dnd5e:read"));

        Navigator.Panel other = nav.handle(MenuIds.of(MenuIds.RUN, form.token()), List.of(), elsewhere);

        assertFalse(other.isRun(), "the ids of one world must not run in the world of another guild");
        assertEquals(MenuStep.HUB, other.state().step());
        assertTrue(nav.handle(MenuIds.of(MenuIds.RUN, form.token()), List.of(), player).isRun());
    }

    @Test
    void backStillFindsItsScreensAfterMorePagesThanOneUserHoldsStates() {
        Navigator.Panel landing = nav.open(MenuHub.SHEET, player);
        Navigator.Panel group = nav.handle(idOf(landing.view(), MenuIds.GROUP), List.of("Items"), player);
        Navigator.Panel pick = nav.handle(idOf(group.view(), MenuIds.CAPABILITY), List.of("use_item"), player);
        for (int i = 0; i < MenuStateCache.DEFAULT_MAX_PER_OWNER + 10; i++) {
            String action = i % 2 == 0 ? MenuIds.NEXT : MenuIds.PREV;
            pick = nav.handle(MenuIds.of(action, pick.token()), List.of(), player);
        }

        Navigator.Panel back = nav.handle(Fakes.button(pick.view(), MenuIds.BACK).getCustomId(),
            List.of(), player);
        assertEquals(MenuStep.CAPABILITY, back.state().step());
        assertEquals("Items", back.state().group());
        assertFalse(back.view().toPlainText().contains("expired"));

        Navigator.Panel top = nav.handle(Fakes.button(back.view(), MenuIds.BACK).getCustomId(),
            List.of(), player);
        assertEquals(MenuStep.HUB, top.state().step());
        assertFalse(top.view().toPlainText().contains("expired"));
    }

    @Test
    void backFindsTheScreenTwoLevelsUpAfterMorePagesThanOneUserHoldsStates() {
        catalog.add(cap("cast", "Cast a spell", "Items", AccessLevel.PLAYER),
            new FormPlan("cast", "Cast a spell", List.of(
                ParamField.pick("spell", "Spell", true, "actor.items"),
                ParamField.text("note", "Note", true))));
        Navigator.Panel landing = nav.open(MenuHub.SHEET, player);
        Navigator.Panel group = nav.handle(idOf(landing.view(), MenuIds.GROUP), List.of("Items"), player);
        Navigator.Panel first = nav.handle(idOf(group.view(), MenuIds.CAPABILITY), List.of("cast"), player);
        Navigator.Panel form = nav.handle(idOf(first.view(), MenuIds.PICK), List.of("Item-1"), player);
        Navigator.Panel pick = nav.handle(idOf(form.view(), MenuIds.CHOOSE), List.of("spell"), player);
        for (int i = 0; i < MenuStateCache.DEFAULT_MAX_PER_OWNER + 10; i++) {
            String action = i % 2 == 0 ? MenuIds.NEXT : MenuIds.PREV;
            pick = nav.handle(MenuIds.of(action, pick.token()), List.of(), player);
        }

        Navigator.Panel up = pick;
        List<MenuStep> steps = new ArrayList<>();
        while (Fakes.has(up.view(), MenuIds.BACK)) {
            up = nav.handle(Fakes.button(up.view(), MenuIds.BACK).getCustomId(), List.of(), player);
            steps.add(up.state().step());
            assertFalse(up.view().toPlainText().contains("expired"), "after " + steps);
        }
        assertTrue(steps.size() >= 3, "the picker is three screens below the landing screen: " + steps);
        assertEquals(MenuStep.CAPABILITY, steps.get(steps.size() - 2), "the action list of the group");
        assertEquals("Items", nav.handle(Fakes.button(pick.view(), MenuIds.BACK).getCustomId(),
            List.of(), player).state().group());
    }

    @Test
    void backToALandingScreenThatTheStoreLostGivesNoNotice() {
        String lostLanding = new Navigator(new MenuStateCache(), catalog).open(MenuHub.SHEET, player).token();
        String token = cache.put("u1", "g1", MenuState.landing(MenuHub.SHEET).toGroup("Checks", lostLanding));

        Navigator.Panel back = nav.handle(MenuIds.of(MenuIds.BACK, token), List.of(), player);

        assertEquals(MenuStep.HUB, back.state().step());
        assertFalse(back.view().toPlainText().contains("expired"), "the landing screen is the same screen");
    }

    @Test
    void backToALowerScreenThatTheStoreLostGivesTheNotice() {
        Navigator other = new Navigator(new MenuStateCache(), catalog);
        Navigator.Panel landing = other.open(MenuHub.SHEET, player);
        String lostGroup = other.handle(idOf(landing.view(), MenuIds.GROUP), List.of("Checks"), player).token();
        String token = cache.put("u1", "g1",
            MenuState.landing(MenuHub.SHEET).toGroup("Checks", null).toCapability("skill_check", lostGroup));

        Navigator.Panel back = nav.handle(MenuIds.of(MenuIds.BACK, token), List.of(), player);

        assertEquals(MenuStep.HUB, back.state().step());
        assertTrue(back.view().toPlainText().contains("That panel expired"));
    }

    @Test
    void cutsTheListOfValuesOfAFormScreen() {
        openTwoStepForm();
        Map<String, String> values = new LinkedHashMap<>();
        for (int i = 1; i <= 7; i++) {
            values.put("text" + i, String.valueOf(i).repeat(3990));
        }
        MenuState state = MenuState.landing(MenuHub.SHEET).toGroup("Checks", null)
            .toCapability("ask_players", null).toForm().withParams(values);

        Navigator.Panel form = nav.render(state, player);

        String text = form.view().toPlainText();
        assertTrue(text.contains("Text 5"));
        assertFalse(text.contains("Text 7"), "seven values of 300 characters are longer than the list");
        assertTrue(text.contains("…"));
    }

    @Test
    void keepsTheStoredPageInsideTheList() {
        Navigator.Panel pick = pickPanel();
        for (int i = 0; i < 12; i++) {
            pick = nav.handle(MenuIds.of(MenuIds.NEXT, pick.token()), List.of(), player);
        }
        assertEquals(4, pick.state().page(), "the list has 5 pages");

        Navigator.Panel previous = nav.handle(MenuIds.of(MenuIds.PREV, pick.token()), List.of(), player);

        assertEquals(3, previous.state().page());
        assertTrue(previous.view().toPlainText().contains("Page 4 of 5"));
    }

    @Test
    void keepsTheStoredPageOfAGroupListAndOfALandingScreenInsideTheList() {
        Navigator.Panel landing = nav.handle(MenuIds.of(MenuIds.NEXT, nav.open(MenuHub.SHEET, player).token()),
            List.of(), player);
        assertEquals(0, landing.state().page());

        Navigator.Panel group = nav.handle(idOf(landing.view(), MenuIds.GROUP), List.of("Checks"), player);
        Navigator.Panel next = nav.handle(MenuIds.of(MenuIds.NEXT, group.token()), List.of(), player);
        assertEquals(0, next.state().page());
    }

    @Test
    void aQuickMarkOnALongIdDrawsNoButtonAndKeepsTheLandingScreen() {
        String longId = "post_" + "x".repeat(85);
        catalog.add(cap(longId, "Long action", "Checks", AccessLevel.PLAYER), FormPlan.empty(longId, "Long action"));
        catalog.markQuick(longId).markQuick("ability_save");

        Navigator.Panel landing = nav.open(MenuHub.SHEET, player);

        List<String> quick = Fakes.buttons(landing.view()).stream()
            .filter(b -> MenuIds.QUICK.equals(MenuIds.action(b.getCustomId())))
            .map(b -> MenuIds.tail(b.getCustomId())).toList();
        assertEquals(List.of("ability_save"), quick);
        assertTrue(Fakes.has(landing.view(), MenuIds.GROUP), "the long action stays in reach in its group");
    }

    @Test
    void saysThatAnActionIsNotOpenAndNotThatAPanelExpired() {
        Navigator.Panel hidden = nav.start("kill_actor", player);
        Navigator.Panel unknown = nav.pick("no_such_action", "uuid", player);

        for (Navigator.Panel panel : List.of(hidden, unknown)) {
            assertEquals(Navigator.Kind.EXPIRED, panel.kind());
            assertTrue(panel.view().toPlainText().contains("That action is not open to you."));
            assertFalse(panel.view().toPlainText().contains("expired"));
        }
    }
}
