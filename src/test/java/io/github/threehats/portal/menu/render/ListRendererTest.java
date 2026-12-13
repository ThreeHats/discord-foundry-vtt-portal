package io.github.threehats.portal.menu.render;

import com.fasterxml.jackson.databind.ObjectMapper;
import net.dv8tion.jda.api.entities.MessageEmbed;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Proves that a long list pages instead of failing.
 *
 * <p>The older party view threw an exception above 25 linked players. These tests hold that
 * failure mode shut.
 */
class ListRendererTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static List<ListRow> rows(int count) {
        List<ListRow> rows = new ArrayList<>(count);
        for (int i = 1; i <= count; i++) {
            rows.add(ListRow.of("Player " + i, "level " + i));
        }
        return rows;
    }

    @Test
    void pagesAListAboveTheFieldLimitInsteadOfFailing() {
        RenderResult result = ListRenderer.render(rows(120), 0, "Party", "~pl0123456789");

        assertEquals(1, result.embeds().size());
        assertEquals(1, result.rows().size());
        assertTrue(result.embeds().get(0).getFooter().getText().contains("Page 1 of 6"));
    }

    @Test
    void showsEveryRowAcrossThePages() {
        List<ListRow> all = rows(113);
        int pages = ListRenderer.page(all, 0).pageCount();
        int seen = 0;
        for (int i = 0; i < pages; i++) {
            seen += ListRenderer.page(all, i).rows().size();
        }

        assertEquals(6, pages);
        assertEquals(113, seen);
    }

    @Test
    void statesThePositionAndTheTotalInTheFooter() {
        MessageEmbed embed = ListRenderer.render(rows(113), 5, "Party", null).embeds().get(0);

        assertEquals("Page 6 of 6 — 101 to 113 of 113.", embed.getFooter().getText());
    }

    @Test
    void staysUnderEveryEmbedLimitWithLongRows() {
        List<ListRow> long_ = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            long_.add(ListRow.of("x".repeat(300), "y".repeat(300)));
        }

        MessageEmbed embed = ListRenderer.render(long_, 0, "Long", null).embeds().get(0);

        assertTrue(embed.getDescription().length() <= EmbedLimits.MAX_DESCRIPTION);
        assertTrue(embed.getLength() <= EmbedLimits.MAX_TOTAL);
        assertTrue(embed.isSendable());
    }

    @Test
    void addsNoPageButtonsForAListThatFitsOnOnePage() {
        RenderResult result = ListRenderer.render(rows(5), 0, "Party", "~pl0123456789");

        assertTrue(result.rows().isEmpty());
    }

    @Test
    void addsNoPageButtonsWithoutAStateToken() {
        RenderResult result = ListRenderer.render(rows(120), 0, "Party", null);

        assertTrue(result.rows().isEmpty());
    }

    @Test
    void clampsAPageIndexOutOfRange() {
        assertEquals(0, ListRenderer.page(rows(30), -5).index());
        assertEquals(1, ListRenderer.page(rows(30), 40).index());
    }

    @Test
    void handlesAnEmptyListWithoutFailing() {
        MessageEmbed embed = ListRenderer.render(List.of(), 0, "Party", null).embeds().get(0);

        assertEquals("Nothing to show.", embed.getDescription());
        assertEquals("The list holds no entry.", embed.getFooter().getText());
    }

    @Test
    void readsRowsOutOfADataArray() throws Exception {
        List<ListRow> read = ListRenderer.rowsFrom(MAPPER.readTree(
            "{\"data\":[{\"name\":\"Torch\",\"type\":\"equipment\"},{\"name\":\"Rope\"}]}"));

        assertEquals(2, read.size());
        assertEquals("Torch", read.get(0).label());
        assertEquals("equipment", read.get(0).detail());
        assertEquals("Rope", read.get(1).label());
    }

    @Test
    void readsRowsOutOfABareArrayAndOutOfPlainStrings() throws Exception {
        assertEquals(2, ListRenderer.rowsFrom(MAPPER.readTree("[\"a\",\"b\"]")).size());
        assertEquals(1, ListRenderer.rowsFrom(MAPPER.readTree("{\"clients\":[{\"id\":\"x\"}]}")).size());
    }

    @Test
    void readsNoRowOutOfAnAnswerThatHoldsNoList() throws Exception {
        assertTrue(ListRenderer.rowsFrom(MAPPER.readTree("{\"success\":true}")).isEmpty());
        assertTrue(ListRenderer.rowsFrom(null).isEmpty());
    }

    @Test
    void marksTheEndOfARowThatItCuts() {
        MessageEmbed embed = ListRenderer.render(
            List.of(ListRow.of("z".repeat(400))), 0, "Long", null).embeds().get(0);

        assertTrue(embed.getDescription().endsWith(EmbedLimits.ELLIPSIS));
        assertFalse(embed.getDescription().length() > ListRenderer.MAX_LINE_LENGTH);
    }

    @Test
    void showsTheRollerTheFormulaAndTheTotalOfARecentRoll() throws Exception {
        List<ListRow> read = ListRenderer.rowsFrom(MAPPER.readTree("""
            { "data": [
              { "id": "AbCdEfGhIjKlMnOp", "messageId": "AbCdEfGhIjKlMnOp",
                "user": { "id": "u1", "name": "Ana" }, "speaker": { "alias": "Kyra" },
                "flavor": "<span class=\\"flavor-text\\">Longsword &amp; <em>Attack</em></span>",
                "rollTotal": 17, "formula": "1d20 + 5" },
              { "id": "QrStUvWxYz012345", "user": { "name": "Ben" }, "speaker": {},
                "flavor": "", "rollTotal": 3.5, "formula": "1d6 / 2" } ] }
            """));

        assertEquals("**Kyra** — Longsword & *Attack* · `1d20 + 5` = **17**", read.get(0).line());
        assertEquals("**Ben** — `1d6 / 2` = **3.5**", read.get(1).line());
    }

    @Test
    void keepsAMarkerCharacterOfTheTextInALabelAndDropsTheMarkers() throws Exception {
        List<ListRow> read = ListRenderer.rowsFrom(MAPPER.readTree("""
            { "results": [ { "id": "r1", "type": "text", "text": "<p><b>2 * 3</b> and <u>a_b</u></p>" } ] }
            """));

        assertEquals("**2 \\* 3 and a\\_b** — text", read.get(0).line());
    }

    @Test
    void showsTheTextOfATableEntryWithoutTheMarkup() throws Exception {
        List<ListRow> read = ListRenderer.rowsFrom(MAPPER.readTree("""
            { "results": [
              { "id": "r1", "type": "text", "name": null,
                "text": "<p>A flask @UUID[Item.abcdefghijklmnop]{Flask}</p>" },
              { "id": "r2", "type": "text", "name": null, "text": "<p></p>" } ] }
            """));

        assertEquals("**A flask Flask** — text", read.get(0).line());
        assertEquals("**r2** — text", read.get(1).line());
    }
}
