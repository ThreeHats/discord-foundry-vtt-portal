package io.github.threehats.portal.menu.render;

import io.github.threehats.portal.format.Markdown;

/**
 * One row of a rendered list.
 *
 * @param label  the name of the row
 * @param detail a second part of the row, or null
 */
public record ListRow(String label, String detail) {

    public ListRow {
        label = label == null || label.isBlank() ? "(no name)" : label;
        detail = detail == null || detail.isBlank() ? null : detail;
    }

    public static ListRow of(String label) {
        return new ListRow(label, null);
    }

    public static ListRow of(String label, String detail) {
        return new ListRow(label, detail);
    }

    /**
     * The row as one line of an embed description.
     *
     * <p>The label is a name from Foundry, thus it gets the markdown escape. The detail is
     * text that the caller made, and it can hold markdown.
     */
    public String line() {
        String name = Markdown.escape(label);
        return detail == null ? "**" + name + "**" : "**" + name + "** — " + detail;
    }
}
