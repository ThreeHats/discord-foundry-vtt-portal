package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.menu.LocalAction;
import net.dv8tion.jda.api.entities.MessageEmbed;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Proves that the sections of {@code /sheet} read these parts of the relay answer: the
 * weight, the purse, the resource meters, the personality entries and the bonus actions.
 *
 * <p>Every payload follows the {@code get-actor-details} handler of the relay module, in
 * {@code src/ts/network/routers/dnd5e.ts}.
 */
class SheetSectionDataTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static JsonNode json(String text) {
        try {
            return MAPPER.readTree(text);
        } catch (Exception e) {
            throw new IllegalArgumentException(e);
        }
    }

    private static String field(MessageEmbed embed, String name) {
        for (MessageEmbed.Field f : embed.getFields()) {
            if (name.equals(f.getName())) return f.getValue();
        }
        return null;
    }

    // ------------------------------------------------------------- inventory

    private static final JsonNode PACK = json("""
        {"data": {
          "stats": {"name": "Vala",
                    "encumbrance": {"value": 78, "max": 240},
                    "currency": {"pp": 0, "gp": 12, "ep": 0, "sp": 5, "cp": 0}},
          "items": [{"name": "Rapier", "type": "weapon", "system": {"quantity": 1}}]
        }}
        """);

    @Test
    @DisplayName("the inventory names the weight and the purse")
    void showsWeightAndPurse() {
        MessageEmbed embed = SheetSections.embed(SheetSection.INVENTORY, PACK.path("data"));
        assertTrue(embed.getDescription().contains("Weight **78**/240"), embed.getDescription());
        String purse = field(embed, "Currency");
        assertNotNull(purse);
        assertTrue(purse.contains("12") && purse.contains("GP"), purse);
        assertTrue(purse.contains("5") && purse.contains("SP"), purse);
        assertFalse(purse.contains("PP"), "a coin the character does not carry stays out");
        assertTrue(purse.indexOf("GP") < purse.indexOf("SP"), "the richest coin leads");
    }

    @Test
    @DisplayName("a world with no encumbrance rule shows no weight, and no zero")
    void hidesTheWeightWhenThereIsNoLimit() {
        assertEquals("", SheetSections.encumbrance(json("{\"value\": 0, \"max\": 0}")));
        assertEquals("", SheetSections.encumbrance(json("{}")));
        assertEquals("", SheetSections.currency(json("{\"gp\": 0, \"sp\": 0}")));
    }

    @Test
    @DisplayName("an empty pack still says so")
    void keepsTheEmptyPackLine() {
        MessageEmbed embed = SheetSections.embed(SheetSection.INVENTORY,
            json("{\"stats\": {}, \"items\": []}"));
        assertEquals("The inventory is empty.", embed.getDescription());
        assertNull(field(embed, "Currency"));
    }

    // ------------------------------------------------------------- resources

    @Test
    @DisplayName("a resource meter shows only when the player set one up")
    void showsTheResourcesInUse() {
        String out = SheetSections.resources(json("""
            {"primary":   {"value": 2, "max": 3, "sr": true,  "lr": false, "label": "Bardic Inspiration"},
             "secondary": {"value": 0, "max": 0, "sr": false, "lr": false, "label": ""},
             "tertiary":  {"value": 1, "max": 1, "sr": false, "lr": true,  "label": ""}}
            """));
        assertTrue(out.contains("**Bardic Inspiration** 2/3 (short rest)"), out);
        assertFalse(out.contains("Secondary"), "an empty slot is absent, not zero");
        assertTrue(out.contains("**Tertiary** 1/1 (long rest)"), out);
    }

    @Test
    @DisplayName("a character with no resources gives no heading")
    void hidesTheResourcesWhenThereAreNone() {
        assertEquals("", SheetSections.resources(json("{}")));
        assertEquals("", SheetSections.resources(MAPPER.missingNode()));
    }

    // ----------------------------------------------------------- personality

    @Test
    @DisplayName("the biography entries lose the markup and keep their length")
    void cleansTheBiographyEntries() {
        JsonNode details = json("""
            {"trait": "<p>I watch the road.</p>", "ideal": "", "goals": "Find the ruin."}
            """);
        assertEquals("I watch the road.", SheetSections.plain(details, "trait", 400));
        assertEquals("", SheetSections.plain(details, "ideal", 400));
        assertEquals("", SheetSections.plain(details, "bond", 400));
        assertEquals("Find the ruin.", SheetSections.plain(details, "goals", 400));
        assertEquals("Find…", SheetSections.plain(details, "goals", 5));
    }

    // ----------------------------------------------- bonus actions, reactions

    @Test
    @DisplayName("dnd5e v4 keeps the cost in an activity")
    void readsTheActivityCost() {
        JsonNode offhand = json("""
            {"name": "Dagger", "type": "weapon",
             "system": {"activities": {"a1": {"activation": {"type": "bonus"}}}}}
            """);
        assertTrue(SheetSections.hasActivationType(offhand, "bonus"));
        assertFalse(SheetSections.hasActivationType(offhand, "action"));
        assertFalse(SheetSections.hasActivationType(offhand, "reaction"));
    }

    @Test
    @DisplayName("dnd5e v3 keeps the cost on the item")
    void readsTheItemCost() {
        JsonNode shield = json("""
            {"name": "Shield", "type": "spell", "system": {"activation": {"type": "reaction"}}}
            """);
        assertTrue(SheetSections.hasActivationType(shield, "reaction"));
        assertFalse(SheetSections.hasActivationType(shield, "bonus"));
    }

    @Test
    @DisplayName("an item with no cost is in no list")
    void readsNoCost() {
        JsonNode rope = json("{\"name\": \"Rope\", \"type\": \"loot\", \"system\": {}}");
        for (String cost : new String[] {"action", "bonus", "reaction"}) {
            assertFalse(SheetSections.hasActivationType(rope, cost), cost);
        }
    }

    @Test
    @DisplayName("the search reaches the two new sections")
    void declaresTheNewSections() {
        assertTrue(ids().contains("sheet:section:bonus"), ids().toString());
        assertTrue(ids().contains("sheet:section:reactions"), ids().toString());
    }

    private static java.util.List<String> ids() {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (LocalAction a : SheetHub.ACTIONS) out.add(a.id());
        return out;
    }
}
