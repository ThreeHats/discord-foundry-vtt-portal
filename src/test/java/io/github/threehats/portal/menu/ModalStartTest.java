package io.github.threehats.portal.menu;

import io.github.threehats.portal.capability.AccessLevel;
import io.github.threehats.portal.capability.CapabilityOverlay;
import io.github.threehats.portal.capability.CapabilityRegistry;
import io.github.threehats.portal.capability.FieldKind;
import io.github.threehats.portal.capability.OverlayDocument;
import io.github.threehats.portal.capability.OverlayLoader;
import io.github.threehats.portal.capability.ParamOverlay;
import io.github.threehats.portal.capability.ParamSource;
import io.github.threehats.portal.capability.RenderKind;
import io.github.threehats.portal.menu.feed.ChoiceListSource;
import io.github.threehats.portal.menu.feed.FixedFeeds;
import io.github.threehats.portal.menu.feed.RelayPickerFeeds;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verifyNoInteractions;

/** Proves the "modal or panel" answer that the bot reads before it acknowledges a click. */
class ModalStartTest {

    private static final CapabilityRegistry REGISTRY =
        CapabilityRegistry.of(OverlayLoader.fromClasspath());

    private static final MenuContext GM =
        new MenuContext("g1", "u1", "f1", true, "dnd5e", Set.of());

    @Test
    @DisplayName("the answer for each capability reads no list from the relay")
    void readsNoRelay() {
        ChoiceListSource lists = FixedFeeds.noLists();
        RelayPickerFeeds feeds = FixedFeeds.empty();
        RegistryCatalog catalog = RegistryCatalog.of(REGISTRY, lists, feeds);
        List<CapabilityView> all = catalog.all(GM);

        for (CapabilityView view : all) {
            catalog.mayStartWithModal(view);
            catalog.pickerLabel(view, "uuid");
        }

        assertFalse(all.isEmpty());
        verifyNoInteractions(lists, feeds);
    }

    @Test
    @DisplayName("a capability with a picker step, a confirm step or no modal field starts on a panel")
    void pickerConfirmAndEmptyPlansStartOnAPanel() {
        RegistryCatalog catalog = RegistryCatalog.of(REGISTRY, FixedFeeds.noLists(), FixedFeeds.empty());
        int pickers = 0;
        for (CapabilityView view : catalog.all(GM)) {
            FormPlan plan = catalog.plan(view, GM);
            boolean typedPick = plan.pickFields().stream().anyMatch(f -> f.kind() == FieldKind.PICK);
            if (typedPick || view.access().requiresConfirm() || plan.modalFields().isEmpty()) {
                assertFalse(catalog.mayStartWithModal(view), view.id());
            }
            pickers += typedPick ? 1 : 0;
        }
        assertTrue(pickers > 10, "the overlay must hold picker capabilities for this test to mean anything");
    }

    @Test
    @DisplayName("each modal that the navigator opens first has a true answer")
    void eachFirstModalHasATrueAnswer() {
        RegistryCatalog catalog = RegistryCatalog.of(REGISTRY, FixedFeeds.noLists(), FixedFeeds.empty());
        Navigator nav = new Navigator(
            new MenuStateCache(500, Duration.ofMinutes(30), System::currentTimeMillis), catalog);
        List<String> wrong = new ArrayList<>();
        int modals = 0;
        for (CapabilityView view : catalog.all(GM)) {
            boolean modal = nav.start(view.id(), GM).isModal();
            modals += modal ? 1 : 0;
            if (modal && !nav.mayStartWithModal(view.id(), GM)) {
                wrong.add(view.id());
            }
        }
        assertEquals(List.of(), wrong, "these capabilities would lose their modal");
        assertTrue(modals > 10, "the overlay must hold modal capabilities for this test to mean anything");
    }

    @Test
    @DisplayName("the picker label of a field is the label of the plan field, and a modal field has none")
    void pickerLabelMatchesThePlan() {
        RegistryCatalog catalog = RegistryCatalog.of(REGISTRY, FixedFeeds.noLists(), FixedFeeds.empty());
        int picks = 0;
        for (CapabilityView view : catalog.all(GM)) {
            for (ParamField field : catalog.plan(view, GM).fields()) {
                String label = catalog.pickerLabel(view, field.name());
                if (field.kind() == FieldKind.PICK) {
                    assertEquals(field.label(), label, view.id() + "#" + field.name());
                    picks++;
                } else {
                    assertEquals(null, label, view.id() + "#" + field.name());
                }
            }
        }
        assertTrue(picks > 10);
    }

    @Test
    @DisplayName("a capability whose typed field has a list starts on a panel")
    void aTextFieldThatAListFillsStartsOnAPanel() {
        // The overlay names a picker for each such field today. This overlay names none.
        String id = "post_stop_sound";
        CapabilityRegistry registry = CapabilityRegistry.of(new OverlayDocument(Map.of(
            id, new CapabilityOverlay(id, MenuHub.ROLL, "Audio", "Stop a sound", AccessLevel.PLAYER, null,
                RenderKind.STATUS, Map.of("src", new ParamOverlay("src", ParamSource.TEXT,
                    "Sound", null, null, null, false, false, List.of(), 0)))),
            Map.of()));
        RegistryCatalog catalog = RegistryCatalog.of(registry, FixedFeeds.noLists(), FixedFeeds.empty());
        CapabilityView view = catalog.find(id, GM).orElseThrow();
        assertTrue(registry.find(id).plan().pickers().isEmpty(), "the registry sees a text field");
        assertFalse(registry.find(id).plan().fields().isEmpty());
        Navigator nav = new Navigator(
            new MenuStateCache(500, Duration.ofMinutes(30), System::currentTimeMillis), catalog);

        assertFalse(catalog.mayStartWithModal(view));
        assertFalse(nav.start(id, GM).isModal(), "the first screen is the picker of the sound");
    }
}
