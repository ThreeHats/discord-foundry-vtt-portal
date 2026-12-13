package io.github.threehats.portal.menu.render;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.format.FoundryHtml;
import io.github.threehats.portal.menu.MenuIds;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.entities.MessageEmbed;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A paged list as an embed.
 *
 * <p>The renderer pages. It never throws on a long list, and it never cuts one in silence.
 *
 * <p>The page holds {@value #ROWS_PER_PAGE} rows, and one row holds
 * {@value #MAX_LINE_LENGTH} characters. The description therefore stays under the Discord
 * limit of {@value EmbedLimits#MAX_DESCRIPTION} characters on every page, whatever the rows
 * carry.
 */
public final class ListRenderer {

    private ListRenderer() {}

    /** The number of rows on one page. */
    public static final int ROWS_PER_PAGE = 20;

    /** The length of one rendered row. */
    public static final int MAX_LINE_LENGTH = 190;

    /**
     * The fields that hold a list in a relay answer.
     *
     * <p>The Foundry module gives each collection its own key, and it does not always use
     * an envelope. {@code /users} answers with an array, {@code /playlists} answers with a
     * {@code playlists} key inside {@code data}, and {@code /macros} answers with a
     * {@code macros} key and no envelope. One key list therefore covers every list answer.
     */
    private static final String[] COLLECTION_KEYS = {
        "data", "entries", "results", "items", "clients", "encounters",
        "scenes", "playlists", "macros", "tables", "actors", "effects", "users", "messages",
        "compendiums", "pages", "targets", "selected", "webhooks"
    };

    /**
     * One page of a list.
     *
     * @param rows      the rows of this page
     * @param index     the page number, counted from 0
     * @param pageCount how many pages the list needs, 1 or more
     * @param total     how many rows the list holds
     * @param offset    the position of the first row of this page
     */
    public record Page(List<ListRow> rows, int index, int pageCount, int total, int offset) {

        public boolean hasPrev() {
            return index > 0;
        }

        public boolean hasNext() {
            return index < pageCount - 1;
        }

        public boolean isEmpty() {
            return rows.isEmpty();
        }

        /** The line that states where the reader stands. It always names the total. */
        public String indicator() {
            if (isEmpty()) {
                return "The list holds no entry.";
            }
            return "Page " + (index + 1) + " of " + pageCount + " — "
                + (offset + 1) + " to " + (offset + rows.size()) + " of " + total + ".";
        }
    }

    /** Cuts one page out of a list. The page index clamps into range. */
    public static Page page(List<ListRow> rows, int index) {
        List<ListRow> all = rows == null ? List.of() : rows;
        int pageCount = Math.max(1, (all.size() + ROWS_PER_PAGE - 1) / ROWS_PER_PAGE);
        int safeIndex = Math.max(0, Math.min(index, pageCount - 1));
        int from = safeIndex * ROWS_PER_PAGE;
        int to = Math.min(all.size(), from + ROWS_PER_PAGE);
        List<ListRow> slice = from >= all.size() ? List.of() : List.copyOf(all.subList(from, to));
        return new Page(slice, safeIndex, pageCount, all.size(), from);
    }

    /**
     * Renders one page of a list.
     *
     * @param rows  every row of the list, not only the page
     * @param index the page number, counted from 0
     * @param title the heading of the embed
     * @param token a state token for the page buttons, or null for a list with no buttons
     */
    public static RenderResult render(List<ListRow> rows, int index, String title, String token) {
        Page page = page(rows, index);
        EmbedBuilder eb = EmbedFactory.base(EmbedLimits.trim(title, EmbedLimits.MAX_TITLE),
            EmbedFactory.COLOR_NORMAL);
        StringBuilder body = new StringBuilder();
        for (ListRow row : page.rows()) {
            body.append(EmbedLimits.trim(row.line(), MAX_LINE_LENGTH)).append('\n');
        }
        if (page.isEmpty()) {
            body.append("Nothing to show.");
        }
        EmbedLimits.description(eb, body.toString().stripTrailing());
        eb.setFooter(page.indicator());
        MessageEmbed embed = EmbedLimits.seal(eb);
        return new RenderResult(List.of(embed), controls(page, token), List.of());
    }

    /**
     * The Previous and Next buttons of a page, or no row when the list needs one page.
     *
     * <p>Each button names the page it opens. The list itself is not stored, thus the handler
     * runs the capability again and renders the answer at that page.
     */
    public static List<ActionRow> controls(Page page, String token) {
        if (token == null || page.pageCount() <= 1) {
            return List.of();
        }
        return List.of(ActionRow.of(
            Button.secondary(MenuIds.withTail(MenuIds.RESULT_PAGE, token,
                    String.valueOf(page.index() - 1)), "Previous").withDisabled(!page.hasPrev()),
            Button.secondary(MenuIds.withTail(MenuIds.RESULT_PAGE, token,
                    String.valueOf(page.index() + 1)), "Next").withDisabled(!page.hasNext())));
    }

    /**
     * Reads rows out of a relay answer.
     *
     * <p>The method accepts a bare array and every key in {@link #COLLECTION_KEYS}. Each
     * element gives a name and a short detail from the usual Foundry keys.
     */
    public static List<ListRow> rowsFrom(JsonNode node) {
        JsonNode array = arrayOf(node);
        List<ListRow> rows = new ArrayList<>();
        if (array == null) {
            return rows;
        }
        for (JsonNode element : array) {
            if (element.isValueNode()) {
                rows.add(ListRow.of(element.asText()));
                continue;
            }
            if (isRoll(element)) {
                rows.add(rollRow(element));
                continue;
            }
            String label = firstText(element, "name", "label", "title");
            if (label == null) {
                // The row escapes its label, thus the marks of the plain line go away first.
                String plain = firstPlain(element, "text", "content");
                label = plain == null ? null : MARKS.matcher(plain).replaceAll(
                    mark -> mark.group(1) == null ? "" : Matcher.quoteReplacement(mark.group(1)));
            }
            if (label == null) {
                label = firstText(element, "id", "_id", "uuid");
            }
            String detail = firstText(element, "type", "documentType");
            if (detail == null) {
                detail = firstPlain(element, "description");
            }
            if (detail == null) {
                detail = firstText(element, "uuid");
            }
            if (detail != null && detail.equals(label)) {
                detail = null;
            }
            rows.add(new ListRow(label, detail));
        }
        return rows;
    }

    /**
     * The emphasis marks that {@link FoundryHtml} writes. The first part is a character that
     * {@link FoundryHtml} escaped inside an emphasis: the character stays, without its backslash.
     */
    private static final Pattern MARKS = Pattern.compile("\\\\([*_~`\\\\])|\\*+|__|~~|`+");

    /** The longest flavor and the longest formula of a roll row. */
    private static final int MAX_ROLL_PART = 70;

    /**
     * True when a row is a roll of the recent rolls list.
     *
     * <p>Such a row has no name. It holds the roller, the flavor, the formula and the total:
     *
     * <pre>{@code
     * { "id": "AbCdEfGhIjKlMnOp", "user": { "name": "Ana" }, "speaker": { "alias": "Kyra" },
     *   "flavor": "Attack Roll", "formula": "1d20 + 5", "rollTotal": 17 }
     * }</pre>
     */
    private static boolean isRoll(JsonNode element) {
        return element.has("formula") && element.has("rollTotal");
    }

    /** A roll as a row: the roller as the label, then the flavor, the formula and the total. */
    private static ListRow rollRow(JsonNode element) {
        String roller = firstText(element.path("speaker"), "alias");
        if (roller == null) {
            roller = firstText(element.path("user"), "name");
        }
        StringBuilder detail = new StringBuilder();
        String flavor = FoundryHtml.toPlainLine(element.path("flavor").asText(""), MAX_ROLL_PART);
        if (!flavor.isBlank()) {
            detail.append(flavor).append(" · ");
        }
        String formula = element.path("formula").asText("").replace('`', ' ').strip();
        if (!formula.isEmpty()) {
            detail.append('`').append(EmbedLimits.trim(formula, MAX_ROLL_PART)).append("` = ");
        }
        JsonNode total = element.path("rollTotal");
        detail.append("**").append(total.isNumber() ? total.asText() : "?").append("**");
        return new ListRow(roller == null ? "Roll" : roller, detail.toString());
    }

    private static JsonNode arrayOf(JsonNode node) {
        if (node == null) {
            return null;
        }
        if (node.isArray()) {
            return node;
        }
        for (String key : COLLECTION_KEYS) {
            JsonNode child = node.get(key);
            if (child != null && child.isArray()) {
                return child;
            }
        }
        return null;
    }

    /**
     * The first of the keys that holds text, as one plain line.
     *
     * <p>These keys are HTML fields in Foundry: the text of a table row, the content of a
     * chat message and the description of a document. A value that holds only markup counts
     * as absent.
     */
    private static String firstPlain(JsonNode node, String... keys) {
        for (String key : keys) {
            String html = firstText(node, key);
            if (html != null) {
                String line = FoundryHtml.toPlainLine(html, MAX_LINE_LENGTH);
                if (!line.isBlank()) {
                    return line;
                }
            }
        }
        return null;
    }

    private static String firstText(JsonNode node, String... keys) {
        for (String key : keys) {
            JsonNode value = node.get(key);
            if (value != null && !value.isNull() && value.isValueNode() && !value.asText().isBlank()) {
                return value.asText();
            }
        }
        return null;
    }
}
