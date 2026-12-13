package io.github.threehats.portal.test;

import net.dv8tion.jda.api.components.Component;
import net.dv8tion.jda.api.components.MessageTopLevelComponent;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.actionrow.ActionRowChildComponent;
import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.components.container.Container;
import net.dv8tion.jda.api.components.section.Section;
import net.dv8tion.jda.api.components.selections.EntitySelectMenu;
import net.dv8tion.jda.api.components.selections.SelectOption;
import net.dv8tion.jda.api.components.selections.StringSelectMenu;
import net.dv8tion.jda.api.components.separator.Separator;
import net.dv8tion.jda.api.components.textdisplay.TextDisplay;

import java.util.ArrayList;
import java.util.List;

/**
 * Flattened, JSON-friendly view of one component, for the test endpoint.
 *
 * <p>{@link #fromRows} gives the flat list of interactive components of the embed path.
 * {@link #fromV2} gives the nested tree of the Components V2 path. The two paths never
 * appear in the same message, so the endpoint reports them in separate fields.
 */
public class ComponentData {
    public String type;        // "button" | "select" | "entityselect" | a V2 type name
    public String customId;
    public String label;       // buttons
    public String style;       // buttons: PRIMARY, SECONDARY, SUCCESS, DANGER, LINK
    public Boolean disabled;   // buttons
    public String placeholder; // selects
    public List<Option> options;
    public String content;     // text displays
    public Integer uniqueId;   // V2 components carry a number, not a customId
    public List<ComponentData> children; // container, section, and action row children

    public static class Option {
        public String label;
        public String value;
        public Option() {}
        public String description;
        public boolean isDefault;
        public Option(String label, String value) { this.label = label; this.value = value; }
    }

    /** Reads the action rows of an embed message. The result holds one entry per interactive child. */
    public static List<ComponentData> fromRows(List<ActionRow> rows) {
        List<ComponentData> out = new ArrayList<>();
        if (rows == null) return out;
        for (ActionRow row : rows) {
            for (ActionRowChildComponent child : row.getComponents()) {
                ComponentData data = fromActionRowChild(child);
                if (data != null) out.add(data);
            }
        }
        return out;
    }

    /**
     * Reads a Components V2 tree. Each entry keeps its children, so a test can walk a
     * container down to the button that it holds.
     */
    public static List<ComponentData> fromV2(List<? extends MessageTopLevelComponent> components) {
        List<ComponentData> out = new ArrayList<>();
        if (components == null) return out;
        for (Component component : components) {
            ComponentData data = fromComponent(component);
            if (data != null) out.add(data);
        }
        return out;
    }

    private static ComponentData fromActionRowChild(ActionRowChildComponent child) {
        if (child instanceof Button b) {
            ComponentData c = new ComponentData();
            c.type = "button";
            c.customId = b.getCustomId();
            c.label = b.getLabel();
            c.style = b.getStyle().name();
            c.disabled = b.isDisabled();
            return c;
        }
        if (child instanceof StringSelectMenu s) {
            ComponentData c = new ComponentData();
            c.type = "select";
            c.customId = s.getCustomId();
            c.placeholder = s.getPlaceholder();
            c.options = new ArrayList<>();
            for (SelectOption o : s.getOptions()) {
                Option option = new Option(o.getLabel(), o.getValue());
                option.description = o.getDescription();
                option.isDefault = o.isDefault();
                c.options.add(option);
            }
            return c;
        }
        if (child instanceof EntitySelectMenu e) {
            ComponentData c = new ComponentData();
            c.type = "entityselect";
            c.customId = e.getCustomId();
            c.placeholder = e.getPlaceholder();
            return c;
        }
        return null;
    }

    private static ComponentData fromComponent(Component component) {
        if (component instanceof ActionRowChildComponent child) {
            ComponentData data = fromActionRowChild(child);
            if (data != null) {
                data.uniqueId = uniqueId(component);
                return data;
            }
        }
        ComponentData data = new ComponentData();
        data.uniqueId = uniqueId(component);
        if (component instanceof TextDisplay t) {
            data.type = "textdisplay";
            data.content = t.getContent();
            return data;
        }
        if (component instanceof Separator) {
            data.type = "separator";
            return data;
        }
        if (component instanceof ActionRow row) {
            data.type = "actionrow";
            data.children = new ArrayList<>();
            for (ActionRowChildComponent child : row.getComponents()) {
                ComponentData childData = fromActionRowChild(child);
                if (childData != null) {
                    childData.uniqueId = uniqueId(child);
                    data.children.add(childData);
                }
            }
            return data;
        }
        if (component instanceof Container container) {
            data.type = "container";
            data.children = new ArrayList<>();
            for (Component child : container.getComponents()) {
                ComponentData childData = fromComponent(child);
                if (childData != null) data.children.add(childData);
            }
            return data;
        }
        if (component instanceof Section section) {
            data.type = "section";
            data.children = new ArrayList<>();
            for (Component child : section.getContentComponents()) {
                ComponentData childData = fromComponent(child);
                if (childData != null) data.children.add(childData);
            }
            ComponentData accessory = fromComponent(section.getAccessory());
            if (accessory != null) data.children.add(accessory);
            return data;
        }
        data.type = component.getType().name().toLowerCase();
        return data;
    }

    private static Integer uniqueId(Component component) {
        int id = component.getUniqueId();
        return id > 0 ? id : null;
    }
}
