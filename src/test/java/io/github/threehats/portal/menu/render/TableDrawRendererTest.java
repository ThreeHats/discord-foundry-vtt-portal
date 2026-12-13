package io.github.threehats.portal.menu.render;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.capability.RenderKind;
import net.dv8tion.jda.api.entities.MessageEmbed;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Proves that a table draw reads as the row it drew.
 *
 * <p>The payloads below are the live answers of {@code POST /tables/{tableId}/roll}, read
 * from the relay of the test world on 2026-08-27.
 */
class TableDrawRendererTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** The live answer of a draw from the "Common Loot" table. */
    private static final String DRAW = """
        { "tableId": "ZpXwBfEuJIusbcxA", "total": 26, "formula": "1d108",
          "results": [ { "id": "O8ZNhJ7qfjlqyHkV", "type": "document", "text": "Flask",
                         "img": "icons/consumables/drinks/tea-jug-gourd-brown.webp",
                         "weight": 1, "range": [26, 26], "drawn": true,
                         "documentCollection": "dnd5e.items",
                         "documentId": "lHS63sC6bypENNlR",
                         "documentUuid": "Compendium.dnd5e.items.Item.lHS63sC6bypENNlR" } ],
          "type": "roll-table-result", "requestId": "roll-1" }
        """;

    /** A dice roll, which must never take the table path. */
    private static final String ROLL = """
        { "formula": "2d20kh1 + 5", "total": 14,
          "dice": [ { "faces": 20, "results": [ { "result": 6, "active": true } ] } ] }
        """;

    private static JsonNode json(String text) {
        try {
            return MAPPER.readTree(text);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static MessageEmbed render(String payload, String title, String table) {
        RenderResult result = Renderers.render(RenderKind.ROLL,
            RenderInput.of(json(payload)).withTitle(title).withSubject(table));
        assertEquals(1, result.embeds().size());
        return result.embeds().get(0);
    }

    @Test
    @DisplayName("a draw is a draw, and a dice roll is not")
    void tellsADrawFromARoll() {
        assertTrue(TableDrawRenderer.isDraw(json(DRAW)));
        assertFalse(TableDrawRenderer.isDraw(json(ROLL)));
        assertFalse(TableDrawRenderer.isDraw(json("{ \"results\": [ { \"text\": \"x\" } ] }")),
            "a results array alone is not a table draw");
        assertFalse(TableDrawRenderer.isDraw(null));
    }

    @Test
    @DisplayName("the card leads with the drawn row, not with the roll total")
    void showsTheDrawnRow() {
        MessageEmbed embed = render(DRAW, "Roll on a table", "Common Loot");
        assertEquals("Common Loot", embed.getTitle(), "the table names the card");
        assertNotNull(embed.getAuthor());
        assertEquals("Roll on a table", embed.getAuthor().getName());
        assertNotNull(embed.getDescription());
        assertTrue(embed.getDescription().startsWith("**Flask**"),
            "the drawn row comes first: " + embed.getDescription());
        assertTrue(embed.getDescription().contains("1d108 = 26"),
            "the roll stays on the card: " + embed.getDescription());
    }

    @Test
    @DisplayName("with no table name the card keeps the action label")
    void fallsBackToTheActionLabel() {
        MessageEmbed embed = render(DRAW, "Roll on a table", null);
        assertEquals("Roll on a table", embed.getTitle());
    }

    @Test
    @DisplayName("several drawn rows read as a list")
    void listsEveryDrawnRow() {
        MessageEmbed embed = render("""
            { "tableId": "t", "total": 3, "formula": "1d6",
              "results": [ { "text": "A torch" }, { "text": "A rope" } ] }
            """, "Roll on a table", "Kit");
        assertTrue(embed.getDescription().contains("- **A torch**"));
        assertTrue(embed.getDescription().contains("- **A rope**"));
    }

    @Test
    @DisplayName("a row with no text falls back to the document, then to the range")
    void fallsBackWhenARowHasNoText() {
        MessageEmbed byDocument = render("""
            { "tableId": "t", "total": 1, "formula": "1d4",
              "results": [ { "documentCollection": "dnd5e.items", "documentId": "abc" } ] }
            """, "Roll on a table", null);
        assertTrue(byDocument.getDescription().contains("dnd5e.items abc"));

        MessageEmbed byRange = render("""
            { "tableId": "t", "total": 4, "formula": "1d6", "results": [ { "range": [3, 5] } ] }
            """, "Roll on a table", null);
        assertTrue(byRange.getDescription().contains("Result 3 to 5"));
    }

    @Test
    @DisplayName("a draw that drew nothing still says so, with the roll")
    void handlesAnEmptyDraw() {
        MessageEmbed embed = render(
            "{ \"tableId\": \"t\", \"total\": 9, \"formula\": \"1d9\", \"results\": [] }",
            "Roll on a table", "Empty table");
        assertTrue(embed.getDescription().contains("drew no row"));
        assertTrue(embed.getDescription().contains("1d9 = 9"));
    }

    @Test
    @DisplayName("a dice roll still renders through the roll formatter")
    void keepsTheDiceRollCard() {
        MessageEmbed embed = render(ROLL, "Show the last roll", null);
        assertTrue(embed.getDescription().contains("= **14**"));
    }

    @Test
    @DisplayName("A row with HTML and a document link reads as plain text")
    void showsTheTextOfAnHtmlRow() {
        JsonNode draw = json("""
            { "tableId": "t1", "total": 3, "formula": "1d6",
              "results": [ { "type": "text", "range": [3, 3],
                "text": "<p>A <strong>flask</strong> @UUID[Item.abcdefghijklmnop]{Flask}</p>" } ] }
            """);

        MessageEmbed embed = TableDrawRenderer.render(draw, "Roll on a table", "Loot").embeds().get(0);

        assertEquals("**A flask Flask**\n*1d6 = 3*", embed.getDescription());
    }
}
