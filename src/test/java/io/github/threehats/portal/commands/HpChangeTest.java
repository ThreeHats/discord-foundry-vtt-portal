package io.github.threehats.portal.commands;

import io.github.threehats.portal.interaction.TestBotButtonInteraction;
import io.github.threehats.portal.interaction.TestBotInteraction;
import io.github.threehats.portal.interaction.TestBotModalInteraction;
import net.dv8tion.jda.api.modals.Modal;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The Heal and Damage card shows the hit points after the change, from the one sheet read. */
class HpChangeTest {

    @Test
    void theChangeStaysBetweenZeroAndTheMaximum() {
        assertEquals(9, SheetHub.hpAfter(4, 5, 10));
        assertEquals(10, SheetHub.hpAfter(8, 5, 10));
        assertEquals(0, SheetHub.hpAfter(3, -5, 10));
        assertEquals(12, SheetHub.hpAfter(7, 5, 0));
    }

    @Test
    void anAmountThatIsNotAWholeNumberNamesTheControlInTheTitle() {
        for (String control : new String[] {SheetHub.HEAL, SheetHub.DAMAGE, SheetHub.TEMP_HP}) {
            TestBotModalInteraction form = new TestBotModalInteraction(control + ":Actor.vex",
                Map.of("amount", "lots"), "111111111111111111", "900", false);

            new SheetHub().handleModal(form);

            assertEquals(SheetHub.hpLabel(control), form.getCapturedEmbeds().get(0).getTitle());
            assertEquals(HitPointChange.NOT_WHOLE, form.getCapturedEmbeds().get(0).getDescription());
        }
        assertEquals("Temporary HP", SheetHub.hpLabel(SheetHub.TEMP_HP));
    }

    @Test
    void anAmountBelowZeroIsRefusedBeforeAnyRead() {
        for (String control : new String[] {SheetHub.HEAL, SheetHub.DAMAGE, SheetHub.TEMP_HP}) {
            TestBotModalInteraction form = new TestBotModalInteraction(control + ":-",
                Map.of("amount", "-5"), "111111111111111111", "900", false);

            // The hub has no service, thus a step past the refusal throws.
            new SheetHub().handleModal(form);

            assertEquals(SheetHub.hpLabel(control), form.getCapturedEmbeds().get(0).getTitle());
            assertEquals("Give a number of 0 or more.", form.getCapturedEmbeds().get(0).getDescription());
        }
    }

    @Test
    void aPanelButtonOpensTheSameModalAsTheAction() {
        TestBotButtonInteraction click = new TestBotButtonInteraction(SheetHub.DAMAGE + ":Actor.vex",
            "111111111111111111", "900", false);

        new SheetHub().handleButton(click);

        Modal modal = click.getCapturedModal();
        // The form keeps the character of the panel that holds the button.
        assertEquals(SheetHub.DAMAGE + ":Actor.vex", modal.getId());
        assertEquals("Damage amount", modal.getTitle());
    }

    @Test
    void aCommandOpensAModalThatNamesNoCharacter() {
        TestBotInteraction command = new TestBotInteraction("sheet", "111111111111111111", "900", false, Map.of());

        new SheetHub().runLocal(command, SheetHub.DAMAGE);

        assertEquals(SheetHub.DAMAGE + ":-!cmd", command.getCapturedModal().getId());
    }
}
