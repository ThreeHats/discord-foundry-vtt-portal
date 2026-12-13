package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Proves that the Traits section reads the trait block of the relay answer.
 *
 * <p>These five readings were the {@code /languages}, {@code /senses}, {@code /resistances},
 * {@code /proficiencies} and {@code /toolproficiencies} commands of the older bot. The relay
 * module sends them in the {@code stats} block. The payloads below follow the
 * {@code get-actor-details} handler in {@code src/ts/network/routers/dnd5e.ts}, which
 * converts each trait to an array of readable names.
 */
class TraitsSectionTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static JsonNode json(String text) {
        try {
            return MAPPER.readTree(text);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    @DisplayName("an array becomes a comma list")
    void listsTheNames() {
        assertEquals("Common, Druidic, Netheril",
            SheetSections.list(json("[\"Common\",\"Druidic\",\"Netheril\"]")));
    }

    @Test
    @DisplayName("an empty or absent trait gives an empty text, thus the field is not drawn")
    void emptyTraitDrawsNothing() {
        assertEquals("", SheetSections.list(json("[]")));
        assertEquals("", SheetSections.list(json("null")));
        assertEquals("", SheetSections.list(json("{}")));
    }

    @Test
    @DisplayName("a blank name in the array does not leave a stray comma")
    void skipsBlankNames() {
        assertEquals("Cold, Fire", SheetSections.list(json("[\"Cold\",\"\",\"Fire\"]")));
    }

    @Test
    @DisplayName("a sense of zero is a sense the character does not have")
    void namesOnlyTheSensesThatExist() {
        String text = SheetSections.senses(json(
            "{\"darkvision\":60,\"blindsight\":0,\"tremorsense\":0,\"truesight\":0,\"units\":\"ft\"}"));
        assertEquals("Darkvision 60 ft", text);
    }

    @Test
    @DisplayName("the senses have a fixed order")
    void sensesHaveAFixedOrder() {
        assertEquals("Darkvision 60 ft, Blindsight 10 ft, Tremorsense 20 ft, Truesight 30 ft",
            SheetSections.senses(json(
                "{\"truesight\":30,\"tremorsense\":20,\"blindsight\":10,\"darkvision\":60,\"units\":\"ft\"}")));
    }

    @Test
    @DisplayName("the units come from the world, thus a metric world reads in metres")
    void usesTheUnitsOfTheWorld() {
        assertTrue(SheetSections.senses(json(
            "{\"darkvision\":18,\"units\":\"m\"}")).contains("18 m"));
    }

    @Test
    @DisplayName("a character with no sense gives an empty text")
    void noSenseDrawsNothing() {
        assertEquals("", SheetSections.senses(json(
            "{\"darkvision\":0,\"blindsight\":0,\"tremorsense\":0,\"truesight\":0,\"units\":\"ft\"}")));
        assertEquals("", SheetSections.senses(json("null")));
    }

    @Test
    @DisplayName("the special text of the senses follows the ranges")
    void keepsTheSpecialSenseText() {
        String text = SheetSections.senses(json(
            "{\"darkvision\":60,\"units\":\"ft\",\"special\":\"Sees through magical darkness\"}"));
        assertEquals("Darkvision 60 ft, Sees through magical darkness", text);
    }

    @Test
    @DisplayName("a world on an older module sends no trait, and the section says so")
    void oldModuleSendsNoTrait() {
        // The relay added these fields with the traits change. A world that runs an older
        // module sends a stats block without them, and every reader must give an empty text
        // rather than a field with nothing in it.
        JsonNode stats = json("{\"name\":\"Vala\",\"ac\":17}");
        assertEquals("", SheetSections.list(stats.path("languages")));
        assertEquals("", SheetSections.list(stats.path("armorProficiencies")));
        assertEquals("", SheetSections.senses(stats.path("senses")));
    }
}
