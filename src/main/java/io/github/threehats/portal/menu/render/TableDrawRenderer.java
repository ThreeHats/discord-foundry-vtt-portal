package io.github.threehats.portal.menu.render;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.format.FoundryHtml;
import net.dv8tion.jda.api.EmbedBuilder;

import java.util.ArrayList;
import java.util.List;

/**
 * A draw from a rollable table.
 *
 * <p>{@code POST /tables/{tableId}/roll} answers with the roll and the drawn rows:
 *
 * <pre>{@code
 * { "tableId": "ZpXwBfEuJIusbcxA", "total": 26, "formula": "1d108",
 *   "results": [ { "text": "Flask", "range": [26, 26], "type": "document",
 *                  "documentUuid": "Compendium.dnd5e.items.Item.lHS63sC6bypENNlR" } ] }
 * }</pre>
 *
 * <p>A table draw answers a question, and the answer is the row. This card therefore shows
 * the drawn text first and the roll on the line below it.
 *
 * <p>The row text is the field the Foundry module normalizes: v12 keeps {@code text} and
 * v13 renamed it to {@code description}, and the module writes both into {@code text}. A row
 * that carries no text at all falls back to the document it points at, then to the range,
 * then to the roll total. A draw therefore always reads as something.
 */
public final class TableDrawRenderer {

    private TableDrawRenderer() {}

    /** The {@code type} value that the relay puts on a table draw. */
    public static final String RESULT_TYPE = "roll-table-result";

    /** How many drawn rows the card lists before it counts the rest. */
    public static final int MAX_ROWS = 10;

    /**
     * True when the answer is a table draw.
     *
     * <p>The test needs both a {@code results} array and a mark that names the table, so a
     * dice roll that carries a {@code results} array of its own can never take this path.
     */
    public static boolean isDraw(JsonNode node) {
        if (node == null || !node.path("results").isArray()) {
            return false;
        }
        return node.has("tableId") || RESULT_TYPE.equals(node.path("type").asText(null));
    }

    /**
     * Renders one draw.
     *
     * @param node  the answer of the roll
     * @param title the capability label, which the card uses when it has no table name
     * @param table the name of the table, or null when the caller does not know it
     */
    public static RenderResult render(JsonNode node, String title, String table) {
        List<String> rows = rows(node);
        String formula = text(node, "formula");
        String total = node.path("total").isNumber() ? node.path("total").asText() : null;

        StringBuilder body = new StringBuilder();
        if (rows.isEmpty()) {
            body.append("The table drew no row.");
        } else if (rows.size() == 1) {
            body.append("**").append(rows.get(0)).append("**");
        } else {
            for (int i = 0; i < Math.min(rows.size(), MAX_ROWS); i++) {
                body.append("- **").append(rows.get(i)).append("**\n");
            }
            if (rows.size() > MAX_ROWS) {
                body.append("- and ").append(rows.size() - MAX_ROWS).append(" more");
            }
        }
        String roll = roll(formula, total);
        if (roll != null) {
            body.append(rows.isEmpty() ? " " : "\n").append(roll);
        }

        EmbedBuilder eb = new EmbedBuilder().setColor(EmbedFactory.COLOR_NORMAL);
        EmbedLimits.title(eb, table == null || table.isBlank() ? title : table);
        if (table != null && !table.isBlank() && title != null && !title.isBlank()) {
            eb.setAuthor(EmbedLimits.trim(title, EmbedLimits.MAX_TITLE));
        }
        EmbedLimits.description(eb, body.toString().stripTrailing());
        return RenderResult.of(EmbedLimits.seal(eb));
    }

    /** The text of every drawn row, in draw order. */
    private static List<String> rows(JsonNode node) {
        List<String> out = new ArrayList<>();
        for (JsonNode row : node.path("results")) {
            String text = plain(text(row, "text"));
            if (text == null) {
                text = plain(text(row, "description", "name"));
            }
            if (text == null) {
                text = documentName(row);
            }
            if (text == null) {
                text = range(row);
            }
            if (text != null) {
                out.add(text.replace('\n', ' ').strip());
            }
        }
        return out;
    }

    /** The longest text of one drawn row. */
    private static final int MAX_ROW_TEXT = 300;

    /**
     * The row text as one plain line, or null when the markup holds no text.
     *
     * <p>The text of a table row is an HTML field in Foundry, and it can hold a document link.
     * The card shows each row in bold, thus the bold marks of the row itself go away.
     */
    private static String plain(String html) {
        if (html == null) {
            return null;
        }
        String line = FoundryHtml.toPlainLine(html, MAX_ROW_TEXT).replace("**", "");
        return line.isBlank() ? null : line;
    }

    /**
     * The name of the document that a row points at.
     *
     * <p>A row of type {@code document} or {@code pack} carries a uuid such as
     * {@code Compendium.dnd5e.items.Item.lHS63sC6bypENNlR}. The last segment is the id, and
     * the segment before it is the document type. Neither is a name, so the card shows the
     * collection and the id, which at least says what was drawn.
     */
    private static String documentName(JsonNode row) {
        String uuid = text(row, "documentUuid");
        String collection = text(row, "documentCollection");
        String id = text(row, "documentId");
        if (uuid == null && id == null) {
            return null;
        }
        String reference = id == null ? uuid : id;
        return collection == null ? reference : collection + " " + reference;
    }

    /** The die range that a row covers, such as {@code 26} or {@code 12 to 15}. */
    private static String range(JsonNode row) {
        JsonNode range = row.path("range");
        if (!range.isArray() || range.isEmpty()) {
            return null;
        }
        int low = range.get(0).asInt();
        int high = range.size() > 1 ? range.get(1).asInt() : low;
        return low == high ? "Result " + low : "Result " + low + " to " + high;
    }

    /** The roll line under the drawn rows, or null when the answer carries no roll. */
    private static String roll(String formula, String total) {
        if (total == null) {
            return formula == null ? null : "*" + formula + "*";
        }
        return formula == null ? "*rolled " + total + "*" : "*" + formula + " = " + total + "*";
    }

    private static String text(JsonNode node, String... fields) {
        if (node == null) {
            return null;
        }
        for (String field : fields) {
            JsonNode value = node.get(field);
            if (value != null && value.isValueNode() && !value.asText().isBlank()
                    && !"null".equals(value.asText())) {
                return value.asText();
            }
        }
        return null;
    }
}
