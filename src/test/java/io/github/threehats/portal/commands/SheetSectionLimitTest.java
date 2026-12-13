package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import net.dv8tion.jda.api.entities.MessageEmbed;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Proves that a section card of {@code /sheet} holds the Discord limits for a character with
 * much data. JDA throws when an embed is too long, thus each test fails on the build of the
 * card when the limit is absent.
 */
class SheetSectionLimitTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static ObjectNode character(String name) {
        ObjectNode data = MAPPER.createObjectNode();
        data.putObject("stats").put("name", name);
        return data;
    }

    private static void assertLegal(MessageEmbed embed) {
        assertTrue(embed.getLength() <= MessageEmbed.EMBED_MAX_LENGTH_BOT, "length " + embed.getLength());
        assertTrue(embed.getFields().size() <= MessageEmbed.MAX_FIELD_AMOUNT);
    }

    @Test
    @DisplayName("notes of 5000 characters give a card")
    void longNotes() {
        ObjectNode data = character("Vala");
        data.putObject("details").put("notes", "word ".repeat(1000));
        MessageEmbed embed = SheetSections.embed(SheetSection.NOTES, data);
        assertTrue(embed.getDescription().length() <= MessageEmbed.DESCRIPTION_MAX_LENGTH);
        assertTrue(embed.getDescription().endsWith("…"));
    }

    @Test
    @DisplayName("the notes keep their paragraphs, and an entity shows as its character")
    void notesAreConverted() {
        ObjectNode data = character("Vala");
        data.putObject("details").put("notes", "<p>Tom &amp; Ann</p><p>Next</p>");
        String text = SheetSections.embed(SheetSection.NOTES, data).getDescription();
        assertTrue(text.matches("(?s)Tom & Ann\\n+Next"), text);
    }

    @Test
    @DisplayName("no notes, empty notes and an empty paragraph all give \"No notes.\"")
    void emptyNotes() {
        ObjectNode absent = character("Vala");
        ObjectNode empty = character("Vala");
        empty.putObject("details").put("notes", "");
        ObjectNode paragraph = character("Vala");
        paragraph.putObject("details").put("notes", "<p></p>");
        for (ObjectNode data : List.of(absent, empty, paragraph)) {
            assertEquals("No notes.", SheetSections.embed(SheetSection.NOTES, data).getDescription());
        }
    }

    @Test
    @DisplayName("a biography entry keeps its paragraphs, and an entity shows as its character")
    void biographyIsConverted() {
        ObjectNode details = MAPPER.createObjectNode().put("trait", "<p>Tom &amp; Ann</p><p>Next</p>");
        String text = SheetSections.plain(details, "trait", 400);
        assertTrue(text.matches("(?s)Tom & Ann\\n+Next"), text);
    }

    @Test
    @DisplayName("a spellbook of 200 spells gives a card that counts the hidden spells")
    void largeSpellbook() {
        ObjectNode data = character("Vala");
        ArrayNode spells = data.putArray("spells");
        for (int level = 0; level < 10; level++) {
            for (int i = 0; i < 20; i++) {
                ObjectNode spell = spells.addObject();
                spell.put("name", "A spell with a long name, number " + i + " of level " + level);
                spell.putObject("system").put("level", level);
            }
        }
        MessageEmbed embed = SheetSections.embed(SheetSection.SPELLS, data);
        assertLegal(embed);
        MessageEmbed.Field last = embed.getFields().get(embed.getFields().size() - 1);
        assertEquals("More", last.getName());
        assertTrue(last.getValue().matches("…and \\d+ more rows"), last.getValue());
        assertEquals("Cantrips", embed.getFields().get(0).getName());
    }

    @Test
    @DisplayName("an inventory of 240 items gives a card")
    void largeInventory() {
        ObjectNode data = character("Vala");
        ArrayNode items = data.putArray("items");
        for (String type : List.of("weapon", "equipment", "consumable", "tool", "loot", "container")) {
            for (int i = 0; i < 40; i++) {
                items.addObject().put("type", type).put("name", "An item with a long name, number " + i);
            }
        }
        assertLegal(SheetSections.embed(SheetSection.INVENTORY, data));
    }

    @Test
    @DisplayName("a group that does not fit in its field ends with the count of its hidden rows")
    void oneLongGroup() {
        ObjectNode data = character("Vala");
        ArrayNode items = data.putArray("items");
        for (int i = 0; i < 100; i++) {
            items.addObject().put("type", "loot").put("name", "A gem with a long name, number " + i);
        }
        MessageEmbed embed = SheetSections.embed(SheetSection.INVENTORY, data);
        String loot = embed.getFields().get(0).getValue();
        assertTrue(loot.length() <= MessageEmbed.VALUE_MAX_LENGTH);
        int shown = loot.split("\n").length - 1;
        assertTrue(loot.endsWith("…and " + (100 - shown) + " more"), loot);
    }

    @Test
    @DisplayName("300 features give a card")
    void manyFeatures() {
        ObjectNode data = character("Vala");
        ArrayNode features = data.putArray("features");
        for (int i = 0; i < 300; i++) {
            features.addObject().put("name", "A feature with a long name, number " + i);
        }
        MessageEmbed embed = SheetSections.embed(SheetSection.FEATURES, data);
        assertTrue(embed.getDescription().length() <= MessageEmbed.DESCRIPTION_MAX_LENGTH);
        assertTrue(embed.getDescription().matches("(?s).*…and \\d+ more"), "no count line");
    }

    @Test
    @DisplayName("a name of 300 characters gives a title for each section")
    void longName() {
        ObjectNode data = character("N".repeat(300));
        for (SheetSection section : SheetSection.values()) {
            MessageEmbed embed = SheetSections.embed(section, data);
            assertTrue(embed.getTitle().length() <= MessageEmbed.TITLE_MAX_LENGTH, section.name());
            // The cut is in the name, thus the title still tells which section the card shows.
            assertTrue(embed.getTitle().matches("N+… — \\S.*"), embed.getTitle());
        }
    }

    @Test
    @DisplayName("a biography with long details gives a card")
    void longBiography() {
        ObjectNode data = character("Vala");
        ObjectNode details = data.putObject("details");
        for (String field : List.of("alignment", "gender", "age", "height", "weight", "eyes", "skin",
                "hair", "faith", "trait", "ideal", "bond", "flaw", "goals", "journal", "biography")) {
            details.put(field, "x".repeat(2000));
        }
        assertLegal(SheetSections.embed(SheetSection.BIO, data));
    }

    @Test
    @DisplayName("all rows fit: no count line")
    void shortListHasNoCount() {
        assertEquals("a\nb\n", SheetSections.fit(List.of("a", "b"), 100));
    }

    @Test
    @DisplayName("a name with Markdown marks keeps the layout of its row in a section")
    void aNameWithMarksKeepsItsRow() {
        ObjectNode data = character("Vala");
        data.putArray("features").addObject().put("name", "Sneak** Attack");
        data.putArray("items").addObject().put("name", "_Rope_").put("type", "loot");
        data.putArray("conditions").addObject().put("name", "~~Prone~~");

        assertEquals("- **Sneak\\*\\* Attack**\n", SheetSections.embed(SheetSection.FEATURES, data).getDescription());
        assertTrue(SheetSections.embed(SheetSection.INVENTORY, data).getFields().get(0).getValue()
            .endsWith("\\_Rope\\_"));
        assertEquals("\\~\\~Prone\\~\\~", SheetSections.embed(SheetSection.STATUS, data).getFields().stream()
            .filter(field -> "Conditions".equals(field.getName())).findFirst().orElseThrow().getValue());
    }

    @Test
    @DisplayName("a world with 300 skills gives a Skills card with a count line")
    void manySkills() {
        ObjectNode data = character("Vala");
        ObjectNode skills = data.putObject("skills");
        for (int i = 0; i < 300; i++) {
            skills.putObject("custom skill " + i).put("total", i).put("value", 1);
        }
        MessageEmbed embed = SheetSections.embed(SheetSection.SKILLS, data);

        assertLegal(embed);
        assertTrue(embed.getDescription().startsWith("**custom skill 0** +0 ◆\n"), embed.getDescription());
        assertTrue(embed.getDescription().matches("(?s).*\\n…and \\d+ more"), embed.getDescription());
    }

    @Test
    @DisplayName("long trait lists give a Traits card that still shows each list")
    void longTraitLists() {
        ObjectNode data = character("N".repeat(300));
        ObjectNode stats = (ObjectNode) data.get("stats");
        List<String> lists = List.of("languages", "damageResistances", "damageImmunities", "damageVulnerabilities",
            "conditionImmunities", "armorProficiencies", "weaponProficiencies", "toolProficiencies");
        for (String list : lists) {
            ArrayNode array = stats.putArray(list);
            for (int i = 0; i < 200; i++) array.add("entry " + i);
        }
        stats.putObject("senses").put("darkvision", 60);
        MessageEmbed embed = SheetSections.embed(SheetSection.TRAITS, data);

        assertLegal(embed);
        assertEquals(List.of("Languages", "Senses", "Resistances", "Immunities", "Vulnerabilities",
            "Condition Immunities", "Armor", "Weapons", "Tools"),
            embed.getFields().stream().map(MessageEmbed.Field::getName).toList());
    }
}
