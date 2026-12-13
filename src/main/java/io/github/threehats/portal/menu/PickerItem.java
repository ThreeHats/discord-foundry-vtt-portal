package io.github.threehats.portal.menu;

import java.util.Locale;
import java.util.Objects;

/**
 * One row of a {@link Picker}.
 *
 * @param id     the value that the menu sends on. It travels as a select option value, so
 *              it stays at or below 100 characters
 * @param label  the text that the user reads. The picker cuts it to 100 characters
 * @param detail a second line under the label, or null. The picker cuts it to 100 characters
 */
public record PickerItem(String id, String label, String detail) {

    /** The longest value that a select option holds. */
    public static final int MAX_VALUE_LENGTH = 100;

    public PickerItem {
        Objects.requireNonNull(id, "id");
        if (id.isBlank()) {
            throw new IllegalArgumentException("A picker item needs an id.");
        }
        if (id.length() > MAX_VALUE_LENGTH) {
            throw new IllegalArgumentException(
                "Picker item id is " + id.length() + " characters. A select option value holds "
                    + MAX_VALUE_LENGTH + ". Shorten the id, or hold it in the state cache.");
        }
        label = label == null || label.isBlank() ? id : label;
        detail = detail == null || detail.isBlank() ? null : detail;
    }

    public static PickerItem of(String id, String label) {
        return new PickerItem(id, label, null);
    }

    public static PickerItem of(String id, String label, String detail) {
        return new PickerItem(id, label, detail);
    }

    /** The text that a search runs over. It holds the label, the detail and the id. */
    public String searchText() {
        StringBuilder sb = new StringBuilder(label.toLowerCase(Locale.ROOT));
        if (detail != null) {
            sb.append(' ').append(detail.toLowerCase(Locale.ROOT));
        }
        sb.append(' ').append(id.toLowerCase(Locale.ROOT));
        return sb.toString();
    }
}
