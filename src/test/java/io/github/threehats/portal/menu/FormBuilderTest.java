package io.github.threehats.portal.menu;

import io.github.threehats.portal.format.Modals;
import io.github.threehats.portal.interaction.TestBotModalInteraction;
import net.dv8tion.jda.api.components.label.Label;
import net.dv8tion.jda.api.components.selections.StringSelectMenu;
import net.dv8tion.jda.api.components.textinput.TextInput;
import net.dv8tion.jda.api.modals.Modal;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Proves the modal split, the carried values and the checks of the form builder. */
class FormBuilderTest {

    private static final List<Modals.Choice> SKILLS = List.of(
        Modals.Choice.of("ath", "Athletics"),
        Modals.Choice.of("acr", "Acrobatics"));

    private static FormPlan plan(ParamField... fields) {
        return new FormPlan("post_dnd5e_skill_check", "Skill check", List.of(fields));
    }

    private static FormPlan sevenFieldPlan() {
        return plan(
            ParamField.choice("skill", "Skill", true, SKILLS),
            ParamField.bool("advantage", "Advantage", false),
            ParamField.text("bonus", "Bonus", false),
            ParamField.number("dc", "Target number", false),
            ParamField.text("flavor", "Flavor", false),
            ParamField.bool("secret", "Secret roll", false),
            ParamField.text("note", "Note", false));
    }

    private static Label labelOf(Modal modal, int index) {
        return assertInstanceOf(Label.class, modal.getComponents().get(index));
    }

    @Test
    void splitsAPlanAboveFiveFieldsIntoTwoModals() {
        FormPlan plan = sevenFieldPlan();

        assertEquals(2, FormBuilder.stepCount(plan));
        assertEquals(5, FormBuilder.fieldsOf(plan, 0).size());
        assertEquals(2, FormBuilder.fieldsOf(plan, 1).size());
        assertTrue(FormBuilder.fieldsOf(plan, 2).isEmpty());
    }

    @Test
    void buildsEachStepInsideTheDiscordComponentLimit() {
        FormPlan plan = sevenFieldPlan();

        Modal first = FormBuilder.build(plan, 0, "menu:form:~sf0123456789", Map.of());
        Modal second = FormBuilder.build(plan, 1, "menu:form:~sf0123456789", Map.of());

        assertEquals(5, first.getComponents().size());
        assertEquals(2, second.getComponents().size());
        assertTrue(first.getComponents().size() <= Modals.MAX_COMPONENTS);
    }

    @Test
    void namesTheStepPositionInTheTitleOfAChain() {
        FormPlan plan = sevenFieldPlan();

        assertEquals("Skill check (1 of 2)", FormBuilder.title(plan, 0));
        assertEquals("Skill check (2 of 2)", FormBuilder.title(plan, 1));
    }

    @Test
    void leavesTheTitleAloneForASingleStep() {
        FormPlan plan = plan(ParamField.text("bonus", "Bonus", false));

        assertEquals("Skill check", FormBuilder.title(plan, 0));
    }

    @Test
    void cutsATitleToTheDiscordLimit() {
        FormPlan plan = new FormPlan("id", "x".repeat(80), List.of(
            ParamField.text("a", "A", false)));

        assertTrue(FormBuilder.title(plan, 0).length() <= FormBuilder.MAX_TITLE_LENGTH);
    }

    @Test
    void rendersAnEnumAsASelectAndABooleanAsAYesOrNoSelect() {
        Modal modal = FormBuilder.build(
            plan(ParamField.choice("skill", "Skill", true, SKILLS),
                 ParamField.bool("advantage", "Advantage", false)),
            0, "menu:form:~sf0123456789", Map.of());

        StringSelectMenu skill = assertInstanceOf(StringSelectMenu.class, labelOf(modal, 0).getChild());
        StringSelectMenu advantage = assertInstanceOf(StringSelectMenu.class, labelOf(modal, 1).getChild());

        assertEquals(2, skill.getOptions().size());
        assertEquals("Athletics", skill.getOptions().get(0).getLabel());
        assertEquals(Modals.TRUE, advantage.getOptions().get(0).getValue());
    }

    @Test
    void carriesAPartialValueBackIntoTheForm() {
        Map<String, String> collected = new LinkedHashMap<>();
        collected.put("skill", "acr");
        collected.put("bonus", "+2");
        collected.put("advantage", Modals.TRUE);

        Modal modal = FormBuilder.build(
            plan(ParamField.choice("skill", "Skill", true, SKILLS),
                 ParamField.text("bonus", "Bonus", false),
                 ParamField.bool("advantage", "Advantage", false)),
            0, "menu:form:~sf0123456789", collected);

        StringSelectMenu skill = assertInstanceOf(StringSelectMenu.class, labelOf(modal, 0).getChild());
        TextInput bonus = assertInstanceOf(TextInput.class, labelOf(modal, 1).getChild());
        StringSelectMenu advantage = assertInstanceOf(StringSelectMenu.class, labelOf(modal, 2).getChild());

        assertTrue(skill.getOptions().stream()
            .anyMatch(o -> o.getValue().equals("acr") && o.isDefault()));
        assertEquals("+2", bonus.getValue());
        assertTrue(advantage.getOptions().stream()
            .anyMatch(o -> o.getValue().equals(Modals.TRUE) && o.isDefault()));
    }

    @Test
    void readsBackOnlyTheFieldsOfOneStep() {
        FormPlan plan = sevenFieldPlan();
        Map<String, String> answers = new LinkedHashMap<>();
        answers.put("skill", "ath");
        answers.put("bonus", " +3 ");
        answers.put("flavor", "");
        answers.put("note", "ignored on step 0");
        TestBotModalInteraction event =
            new TestBotModalInteraction("menu:form:~sf0123456789", answers, "u1", "g1", false);

        Map<String, String> read = FormBuilder.read(plan, 0, event);

        assertEquals("ath", read.get("skill"));
        assertEquals("+3", read.get("bonus"));
        assertFalse(read.containsKey("flavor"));
        assertFalse(read.containsKey("note"));
    }

    @Test
    void namesEveryMissingRequiredValue() {
        FormPlan plan = plan(
            ParamField.choice("skill", "Skill", true, SKILLS),
            ParamField.text("target", "Target", true));

        List<String> problems = FormBuilder.validate(plan, Map.of("skill", "ath"));

        assertEquals(List.of("Target is a required value."), problems);
        assertFalse(FormBuilder.complete(plan, Map.of("skill", "ath")));
    }

    @Test
    void refusesAValueThatIsNotANumber() {
        FormPlan plan = plan(ParamField.number("dc", "Target number", false));

        assertTrue(FormBuilder.validate(plan, Map.of("dc", "15")).isEmpty());
        assertTrue(FormBuilder.validate(plan, Map.of("dc", "-2.5")).isEmpty());
        assertEquals(1, FormBuilder.validate(plan, Map.of("dc", "high")).size());
        assertTrue(FormBuilder.validate(plan, Map.of("dc", "high")).get(0).contains("needs a number"));
    }

    @Test
    void refusesAChoiceThatTheListDoesNotHold() {
        FormPlan plan = plan(ParamField.choice("skill", "Skill", true, SKILLS));

        assertEquals(1, FormBuilder.validate(plan, Map.of("skill", "made-up")).size());
    }

    @Test
    void countsAPickerValueTowardsTheRequiredValues() {
        FormPlan plan = plan(ParamField.pick("itemUuid", "Item", true, "actor.items"));

        assertFalse(FormBuilder.complete(plan, Map.of()));
        assertTrue(FormBuilder.complete(plan, Map.of("itemUuid", "Actor.a.Item.b")));
        assertEquals(0, FormBuilder.stepCount(plan));
    }

    @Test
    void namesAChoiceFieldThatNeedsAPickerInstead() {
        List<Modals.Choice> many = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            many.add(Modals.Choice.of("id" + i, "Option " + i));
        }
        FormPlan plan = plan(ParamField.choice("scene", "Scene", true, many));

        assertEquals(1, FormBuilder.oversizedChoiceFields(plan).size());
        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
            () -> FormBuilder.build(plan, 0, "menu:form:~sf0123456789", Map.of()));
        assertTrue(thrown.getMessage().contains("picker"));
    }

    @Test
    void refusesAStepThatHoldsNoField() {
        FormPlan plan = FormPlan.empty("post_ping", "Ping");

        assertEquals(0, FormBuilder.stepCount(plan));
        assertThrows(IllegalArgumentException.class,
            () -> FormBuilder.build(plan, 0, "menu:form:~sf0123456789", Map.of()));
    }

    private static final List<Modals.Choice> TOKENS = List.of(
        Modals.Choice.of("Scene.s1.Token.t1", "Goblin"),
        Modals.Choice.of("Scene.s1.Token.t2", "Orc"),
        Modals.Choice.of("Scene.s1.Token.t3", "Wolf"));

    @Test
    void readsAMultiSelectAsAJsonArray() {
        FormPlan plan = plan(ParamField.multi("uuids", "Tokens", true, TOKENS));
        TestBotModalInteraction event = new TestBotModalInteraction("menu:form:~sf0123456789",
            Map.of(), Map.of("uuids", List.of("Scene.s1.Token.t1", "Scene.s1.Token.t3")),
            "u1", "g1", false);

        Map<String, String> read = FormBuilder.read(plan, 0, event);

        assertEquals("[\"Scene.s1.Token.t1\",\"Scene.s1.Token.t3\"]", read.get("uuids"));
        assertEquals(List.of("Scene.s1.Token.t1", "Scene.s1.Token.t3"), FormBuilder.picked(read.get("uuids")));
        assertTrue(FormBuilder.validate(plan, read).isEmpty());
        assertEquals("Goblin, Wolf", plan.field("uuids").labelOf(read.get("uuids")));
    }

    @Test
    void rendersAMultiSelectThatTakesEveryOptionAndKeepsThePicks() {
        Modal modal = FormBuilder.build(plan(ParamField.multi("uuids", "Tokens", true, TOKENS)),
            0, "menu:form:~sf0123456789", Map.of("uuids", "[\"Scene.s1.Token.t2\"]"));

        StringSelectMenu menu = assertInstanceOf(StringSelectMenu.class, labelOf(modal, 0).getChild());

        assertEquals(1, menu.getMinValues());
        assertEquals(3, menu.getMaxValues());
        assertTrue(menu.getOptions().stream()
            .anyMatch(o -> o.getValue().equals("Scene.s1.Token.t2") && o.isDefault()));
    }

    @Test
    void refusesAnEmptyOrUnknownMultiSelect() {
        FormPlan plan = plan(ParamField.multi("uuids", "Tokens", true, TOKENS));

        assertEquals(List.of("Tokens is a required value."), FormBuilder.validate(plan, Map.of("uuids", "[]")));
        assertEquals(List.of("Tokens does not accept `Scene.s1.Token.zz`."),
            FormBuilder.validate(plan, Map.of("uuids", "[\"Scene.s1.Token.zz\"]")));
    }

    @Test
    void anOptionalMultiSelectStillNeedsOnePick() {
        FormPlan plan = plan(ParamField.multi("uuids", "Tokens", false, TOKENS));

        StringSelectMenu menu = assertInstanceOf(StringSelectMenu.class,
            labelOf(FormBuilder.build(plan, 0, "menu:form:~sf0123456789", Map.of()), 0).getChild());

        assertEquals(1, menu.getMinValues());
        assertEquals(List.of("Tokens is a required value."), FormBuilder.validate(plan, Map.of()));
    }

    @Test
    void aMultiSelectShowsTheDetailOfEachOption() {
        List<Modals.Choice> twins = List.of(
            Modals.Choice.of("Scene.s1.Token.aaaaaa1", "Goblin (aaaaaa)", "Initiative 12"),
            Modals.Choice.of("Scene.s1.Token.bbbbbb2", "Goblin (bbbbbb)", "Hidden token"));
        FormPlan plan = plan(ParamField.multi("uuids", "Tokens", true, twins));

        StringSelectMenu menu = assertInstanceOf(StringSelectMenu.class,
            labelOf(FormBuilder.build(plan, 0, "menu:form:~sf0123456789", Map.of()), 0).getChild());

        assertEquals("Initiative 12", menu.getOptions().get(0).getDescription());
        assertEquals("Hidden token", menu.getOptions().get(1).getDescription());
        assertEquals("Goblin (aaaaaa), Goblin (bbbbbb)", plan.field("uuids")
            .labelOf("[\"Scene.s1.Token.aaaaaa1\",\"Scene.s1.Token.bbbbbb2\"]"));
    }

    @Test
    void refusesAYesOrNoValueThatIsNeither() {
        FormPlan plan = plan(ParamField.bool("advantage", "Advantage", false));

        assertTrue(FormBuilder.validate(plan, Map.of("advantage", Modals.TRUE)).isEmpty());
        assertTrue(FormBuilder.validate(plan, Map.of("advantage", Modals.FALSE)).isEmpty());
        assertTrue(FormBuilder.validate(plan, Map.of()).isEmpty());
        assertEquals(List.of("Advantage needs Yes or No."),
            FormBuilder.validate(plan, Map.of("advantage", "maybe; DROP")));
    }
}
