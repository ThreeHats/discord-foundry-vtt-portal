package io.github.threehats.portal.format;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import net.dv8tion.jda.api.entities.MessageEmbed;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Proves that a death save card carries the running tally.
 *
 * <p>Three failures end the character. The one roll does not say how near that is, thus the
 * player needs the count. The relay sends it with every death save answer, and the card
 * dropped it.
 */
class RollFormatterTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static JsonNode json(String text) {
        try {
            return MAPPER.readTree(text);
        } catch (Exception e) {
            throw new IllegalArgumentException(e);
        }
    }

    private static String field(JsonNode node, String name) {
        MessageEmbed embed = RollFormatter.formatRoll(node, "Death save", null);
        for (MessageEmbed.Field f : embed.getFields()) {
            if (name.equals(f.getName())) return f.getValue();
        }
        return null;
    }

    /** The answer of /dnd5e/death-save, as the relay module builds it. */
    private static final JsonNode DEATH_SAVE = json("""
        {
          "actorUuid": "Actor.aaaa",
          "total": 9,
          "formula": "1d20",
          "result": "9",
          "deathSaves": {"success": 1, "failure": 2}
        }
        """);

    @Test
    @DisplayName("the card shows the successes and the failures so far")
    void showsTheTally() {
        String tally = field(DEATH_SAVE, "Death Saves");
        assertNotNull(tally);
        assertTrue(tally.contains("Success ⬤○○"), tally);
        assertTrue(tally.contains("Failure ⬤⬤○"), tally);
    }

    @Test
    @DisplayName("the sheet and the card draw the same tally")
    void matchesTheSheet() {
        assertEquals(CharacterSheetBuilder.deathSaveTally(DEATH_SAVE.path("deathSaves")),
            field(DEATH_SAVE, "Death Saves"));
    }

    @Test
    @DisplayName("an ability check carries no tally, thus the card has none")
    void addsNothingToAnOtherRoll() {
        JsonNode check = json("""
            {"roll": {"total": 17, "formula": "1d20 + 4",
             "dice": [{"faces": 20, "results": [{"result": 13, "active": true}]}]}}
            """);
        assertNull(field(check, "Death Saves"));
    }

    @Test
    @DisplayName("an HTML flavor as the heading shows as plain text")
    void cleansAnHtmlHeading() {
        MessageEmbed embed = RollFormatter.formatRoll(json("{\"formula\":\"1d20\",\"total\":9}"),
            "<span class=\"flavor-text\">Longsword &amp; <em>Attack</em></span>", "Kyra");

        assertEquals("Longsword & *Attack*", embed.getTitle());
    }

    @Test
    @DisplayName("a long flavor, a long formula and a long roller name give a card that Discord accepts")
    void cutsLongRollText() {
        JsonNode roll = json("{\"formula\":\"" + "1d6 + ".repeat(1200) + "1\",\"total\":9,"
            + "\"isCritical\":true,\"dice\":[{\"faces\":20,\"results\":[{\"result\":20}]}],"
            + "\"flavor\":\"" + "<b>flavor</b> ".repeat(60) + "\"}");

        MessageEmbed byFlavor = RollFormatter.formatRoll(roll, null, "R".repeat(300));
        MessageEmbed byTitle = RollFormatter.formatRoll(roll, "t".repeat(300), "  ");

        assertTrue(byFlavor.isSendable());
        assertTrue(byFlavor.getTitle().endsWith(" — **CRITICAL HIT!**"), byFlavor.getTitle());
        assertEquals(256, byFlavor.getAuthor().getName().length());
        assertTrue(byTitle.isSendable());
        assertNull(byTitle.getAuthor());
    }

    @Test
    @DisplayName("a total with a fraction keeps the fraction, and a whole total shows no decimal point")
    void keepsAFractionalTotal() {
        assertEquals("**1d6 / 2**\n= **3.5**",
            RollFormatter.formatRoll(json("{\"formula\":\"1d6 / 2\",\"total\":3.5}"), "Half", null).getDescription());
        assertEquals("**1d6**\n= **4**",
            RollFormatter.formatRoll(json("{\"formula\":\"1d6\",\"rollTotal\":4.0}"), "Whole", null).getDescription());
        assertEquals("**?**\n= **0**",
            RollFormatter.formatRoll(json("{\"total\":\"x\"}"), "Odd", null).getDescription());
        assertEquals("**1d20**\n= **17**",
            RollFormatter.formatRoll(json("{\"formula\":\"1d20\",\"total\":\"17\"}"), "Text", null).getDescription());
    }
}
