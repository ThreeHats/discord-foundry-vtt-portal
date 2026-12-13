package io.github.threehats.portal.menu;

import io.github.threehats.portal.capability.AccessLevel;
import io.github.threehats.portal.capability.RenderKind;

import java.util.Objects;

/**
 * One capability as the menu shows it.
 *
 * <p>{@link RegistryCatalog} builds this record from a {@code CapabilityEntry}. A menu test
 * builds one with no generated {@code Capability} behind it.
 *
 * <p>This is one of the two kinds of {@link MenuAction}. A {@link LocalAction} is the other,
 * and it stands for a control that the bot runs itself. One search reads both kinds.
 *
 * @param id      the OpenAPI {@code operationId}. It travels as a select option value, so
 *                it stays at or below 100 characters
 * @param label   the text that the user reads
 * @param hub     the hub that lists it
 * @param group   the second level menu label inside the hub
 * @param access  how much authority it needs
 * @param system  the game system it needs, or null for any system
 * @param render  the renderer that formats the answer
 * @param scope   the relay key scope it needs, or null when none is known
 * @param summary one line of help. The capability list shows it under the label
 */
public record CapabilityView(
        String id,
        String label,
        MenuHub hub,
        String group,
        AccessLevel access,
        String system,
        RenderKind render,
        String scope,
        String summary) implements MenuAction {

    /** The longest id that a select option value holds. */
    public static final int MAX_ID_LENGTH = 100;

    public CapabilityView {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(hub, "hub");
        if (id.isBlank()) {
            throw new IllegalArgumentException("A capability needs an id.");
        }
        if (id.length() > MAX_ID_LENGTH) {
            throw new IllegalArgumentException(
                "Capability id " + id + " is " + id.length()
                    + " characters. A select option value holds " + MAX_ID_LENGTH + ".");
        }
        label = label == null || label.isBlank() ? id : label;
        group = group == null ? "" : group;
        access = access == null ? AccessLevel.DEFAULT : access;
        render = render == null ? RenderKind.RAW : render;
        summary = summary == null ? "" : summary;
    }
}
