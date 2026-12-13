package io.github.threehats.portal.format;

import io.github.threehats.portal.interaction.TestBotModalInteraction;
import net.dv8tion.jda.api.components.label.Label;
import net.dv8tion.jda.api.components.selections.StringSelectMenu;
import net.dv8tion.jda.api.components.textinput.TextInputStyle;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Proves that a modal can hold a select menu and that the bot reads every picked value. */
class ModalsTest {

    private static final List<Modals.Choice> ABILITIES = List.of(
        Modals.Choice.of("str", "Strength"),
        Modals.Choice.of("dex", "Dexterity"),
        Modals.Choice.of("con", "Constitution"));

    private static StringSelectMenu menuOf(Label label) {
        return assertInstanceOf(StringSelectMenu.class, label.getChild());
    }

    @Test
    void buildsASingleChoiceSelect() {
        StringSelectMenu menu = menuOf(Modals.select("ability", "Ability", ABILITIES, true));

        assertEquals("ability", menu.getCustomId());
        assertEquals(3, menu.getOptions().size());
        assertEquals("Strength", menu.getOptions().get(0).getLabel());
        assertEquals("str", menu.getOptions().get(0).getValue());
        assertEquals(1, menu.getMinValues());
        assertEquals(1, menu.getMaxValues());
        assertEquals(Boolean.TRUE, menu.isRequired());
    }

    @Test
    void lowersTheMaximumToTheOptionCount() {
        StringSelectMenu menu = menuOf(Modals.multiSelect("skills", "Skills", ABILITIES, 1, 10));

        assertEquals(1, menu.getMinValues());
        assertEquals(3, menu.getMaxValues());
    }

    @Test
    void buildsAYesOrNoSelect() {
        StringSelectMenu menu = menuOf(Modals.bool("advantage", "Advantage", true));

        assertEquals(2, menu.getOptions().size());
        assertEquals(Modals.TRUE, menu.getOptions().get(0).getValue());
        assertEquals(Modals.FALSE, menu.getOptions().get(1).getValue());
    }

    @Test
    void refusesMoreThanTwentyFiveOptions() {
        List<Modals.Choice> many = new ArrayList<>();
        for (int i = 0; i <= Modals.MAX_OPTIONS; i++) many.add(Modals.Choice.of("v" + i, "Option " + i));

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
            () -> Modals.select("spell", "Spell", many, true));
        assertTrue(error.getMessage().contains("25"));
    }

    @Test
    void refusesMoreThanFiveComponents() {
        Label field = Modals.field("note", "Note", TextInputStyle.SHORT, false);
        Label[] six = new Label[Modals.MAX_COMPONENTS + 1];
        for (int i = 0; i < six.length; i++) six[i] = field;

        assertThrows(IllegalArgumentException.class, () -> Modals.modal("roll", "Roll", six));
    }

    @Test
    void readsEveryValueOfAMultiSelect() {
        TestBotModalInteraction modal = new TestBotModalInteraction(
            "roll:save",
            Map.of("advantage", Modals.TRUE),
            Map.of("abilities", List.of("str", "dex")),
            "user-1", "guild-1", false);

        assertEquals(List.of("str", "dex"), modal.getValues("abilities"));
        assertEquals("str", modal.getValue("abilities"));
        assertTrue(modal.getBoolean("advantage"));
        assertEquals(List.of(), modal.getValues("missing"));
    }
}
