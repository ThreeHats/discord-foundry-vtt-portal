package io.github.threehats.portal.format;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import net.dv8tion.jda.api.entities.MessageEmbed;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Proves that the sheet reads the field names that the relay sends.
 *
 * <p>The bot read {@code stats.initiative}, {@code stats.prof}, {@code ab.saveProficient},
 * {@code ab.saveBonus} and {@code spells.spell1}. The relay sends {@code initBonus},
 * {@code profBonus}, {@code proficient}, {@code save} and {@code spellSlots.spell1}. Every
 * reader therefore fell back to its default, and no message showed it: an initiative of +0
 * and an empty save list look like a character, not like a defect.
 *
 * <p>The payloads below follow the {@code get-actor-details} handler of the relay module,
 * in {@code src/ts/network/routers/dnd5e.ts}.
 */
class CharacterSheetBuilderTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static JsonNode json(String text) {
        try {
            return MAPPER.readTree(text);
        } catch (Exception e) {
            throw new IllegalArgumentException(e);
        }
    }

    /** A rogue with five levels, as the relay sends it. */
    private static final JsonNode ROGUE = json("""
        {
          "uuid": "Actor.aaaa",
          "stats": {
            "name": "Vala", "img": "icons/svg/mystery-man.svg", "uuid": "Actor.aaaa",
            "level": 5, "profBonus": 3, "ac": 17,
            "hp": {"value": 30, "max": 44, "temp": 0},
            "speed": 30, "exhaustion": 0, "inspiration": true, "initBonus": 4,
            "deathSaves": {"success": 0, "failure": 0},
            "encumbrance": {"value": 78, "max": 240},
            "currency": {"pp": 0, "gp": 12, "ep": 0, "sp": 5, "cp": 0}
          },
          "abilities": {
            "str": {"value": 10, "mod": 0, "save": 0, "proficient": 0},
            "dex": {"value": 18, "mod": 4, "save": 7, "proficient": 1},
            "con": {"value": 14, "mod": 2, "save": 2, "proficient": 0},
            "int": {"value": 13, "mod": 1, "save": 4, "proficient": 1},
            "wis": {"value": 12, "mod": 1, "save": 1, "proficient": 0},
            "cha": {"value": 8,  "mod": -1, "save": -1, "proficient": 0}
          },
          "details": {
            "race": "Elf", "background": "Outlander", "class": "Rogue",
            "alignment": "Chaotic Neutral", "biography": "", "age": "", "height": "",
            "weight": "", "eyes": "", "skin": "", "hair": "", "faith": "", "gender": "",
            "trait": "", "ideal": "", "bond": "", "flaw": "", "notes": "",
            "journal": "", "goals": ""
          },
          "conditions": []
        }
        """);

    private static String description(JsonNode data) {
        String desc = CharacterSheetBuilder.embed(data).getDescription();
        return desc == null ? "" : desc;
    }

    private static String field(JsonNode data, String namePart) {
        for (MessageEmbed.Field f : CharacterSheetBuilder.embed(data).getFields()) {
            if (f.getName() != null && f.getName().contains(namePart)) return f.getValue();
        }
        return null;
    }

    // ------------------------------------------------- the five name defects

    @Test
    @DisplayName("the initiative comes from initBonus, not from initiative")
    void readsInitBonus() {
        assertTrue(description(ROGUE).contains("Init **+4**"));
        assertFalse(description(json("{\"stats\": {\"initiative\": 4}}")).contains("Init **+4**"),
            "the relay sends no field named initiative, thus the bot must not read one");
    }

    @Test
    @DisplayName("the proficiency bonus comes from profBonus, not from prof")
    void readsProfBonus() {
        assertTrue(description(ROGUE).contains("Prof **+3**"));
        assertFalse(description(json("{\"stats\": {\"prof\": 3}}")).contains("Prof"));
    }

    @Test
    @DisplayName("the proficient saves come from proficient and save")
    void readsSaveProficiencyAndBonus() {
        String saves = field(ROGUE, "Proficient saves");
        assertNotNull(saves, "a rogue is proficient in two saves");
        assertTrue(saves.contains("DEX +7"), saves);
        assertTrue(saves.contains("INT +4"), saves);
        assertFalse(saves.contains("STR"), "an unproficient save stays out of the list");
        assertFalse(saves.contains("+4  DEX"), "the bonus is save, not mod");
    }

    @Test
    @DisplayName("the slots come from spellSlots, not from the spell item list")
    void readsSpellSlots() {
        JsonNode wizard = json("""
            {"stats": {"name": "Ela"},
             "spells": [{"name": "Fireball", "type": "spell"}],
             "spellSlots": {"spell1": {"value": 3, "max": 4}, "spell3": {"value": 0, "max": 2}}}
            """);
        assertEquals("1st: ⬤⬤⬤○  3rd: ○○", field(wizard, "Spell Slots"));
    }

    @Test
    @DisplayName("a warlock sees the pact slots and the level they cast at")
    void readsPactSlots() {
        JsonNode warlock = json("""
            {"stats": {"name": "Orin"},
             "spellSlots": {"pact": {"value": 1, "max": 2, "level": 3}}}
            """);
        assertEquals("Pact (3rd): ⬤○", field(warlock, "Spell Slots"));
    }

    @Test
    @DisplayName("the old spells node gives no slots any more")
    void ignoresTheOldSlotLocation() {
        JsonNode stale = json("{\"stats\": {}, \"spells\": {\"spell1\": {\"value\": 3, \"max\": 4}}}");
        assertNull(field(stale, "Spell Slots"));
    }

    // ------------------------------------------------------- the new readings

    @Test
    @DisplayName("a character that is down shows the death save tally")
    void showsTheDeathSaveTally() {
        JsonNode down = json("""
            {"stats": {"name": "Vala", "hp": {"value": 0, "max": 44},
                       "deathSaves": {"success": 2, "failure": 1}}}
            """);
        assertTrue(description(down).contains("Death Saves  Success ⬤⬤○  Failure ⬤○○"),
            description(down));
    }

    @Test
    @DisplayName("a healthy character with an empty tally shows no death save line")
    void hidesAnEmptyDeathSaveTally() {
        assertFalse(description(ROGUE).contains("Death Saves"));
    }

    @Test
    @DisplayName("the sheet names the race, the background and the inspiration")
    void showsOriginAndInspiration() {
        String desc = description(ROGUE);
        assertTrue(desc.contains("Elf"), desc);
        assertTrue(desc.contains("Outlander"), desc);
        assertTrue(desc.contains("Inspiration"), desc);
        assertEquals("Vala — Level 5 Rogue", CharacterSheetBuilder.embed(ROGUE).getTitle());
    }

    // --------------------------------------------------------- absent values

    @Test
    @DisplayName("the relay marker for a missing item never reaches the reader")
    void dropsTheQuestionMark() {
        JsonNode blank = json("""
            {"stats": {"name": "Nobody", "level": 3},
             "details": {"race": "?", "background": "?", "class": "?"}}
            """);
        assertFalse(description(blank).contains("?"), description(blank));
        assertEquals("Nobody — Level 3", CharacterSheetBuilder.embed(blank).getTitle());
    }

    @Test
    @DisplayName("an empty payload gives an empty sheet and no headings")
    void degradesQuietly() {
        JsonNode empty = json("{}");
        MessageEmbed sheet = CharacterSheetBuilder.embed(empty);
        assertEquals("Unknown", sheet.getTitle());
        assertNull(field(empty, "Spell Slots"));
        assertNull(field(empty, "Proficient saves"));
        assertFalse(description(empty).contains("Death Saves"));
        assertFalse(description(empty).contains("Inspiration"));
        assertFalse(description(empty).contains("null"));
    }

    @Test
    @DisplayName("a long name, an empty name, many conditions and a portrait URL with a space give a sheet")
    void drawsASheetForOddText() {
        StringBuilder conditions = new StringBuilder();
        for (int i = 0; i < 300; i++) {
            conditions.append(i == 0 ? "" : ",").append("{\"name\":\"Condition number ").append(i).append("\"}");
        }
        String rest = ",\"hp\":{\"value\":5,\"max\":10},\"level\":3,\"img\":\"https://ex ample.com/a b.png\"},"
            + "\"abilities\":{},\"conditions\":[" + conditions + "]}";

        MessageEmbed longName = CharacterSheetBuilder.embed(json("{\"stats\":{\"name\":\"" + "N".repeat(300) + "\"" + rest));
        MessageEmbed noName = CharacterSheetBuilder.embed(json("{\"stats\":{\"name\":\"\",\"img\":\"https://example.com/a.png\"},"
            + "\"abilities\":{}}"));

        assertTrue(longName.isSendable());
        assertEquals(256, longName.getTitle().length());
        assertNull(longName.getThumbnail());
        assertEquals("Unknown", noName.getTitle());
        assertEquals("https://example.com/a.png", noName.getThumbnail().getUrl());
    }
}
