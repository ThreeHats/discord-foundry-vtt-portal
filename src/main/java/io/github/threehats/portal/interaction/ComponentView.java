package io.github.threehats.portal.interaction;

import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.components.MessageTopLevelComponent;
import net.dv8tion.jda.api.components.textdisplay.TextDisplay;
import net.dv8tion.jda.api.components.utils.ComponentIterator;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.MessageEmbed;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * A Components V2 message body.
 *
 * <p>Components V2 replaces the embed. Discord marks such a message with a flag, and it
 * refuses a message that holds both the flag and an embed. This type holds the component
 * tree alone. It carries no embed and no plain content, so a caller cannot mix the two
 * systems. Send it with {@link BotHook#sendComponents} or {@link BotHook#editComponents}.
 * Those methods give a {@link BotV2Action}, which also has no embed method.
 *
 * <p>The tree holds at most {@value #MAX_TREE_SIZE} components in total, and the text in
 * the tree holds at most {@value #MAX_TEXT_LENGTH} characters. The factory methods below
 * reject a tree above either limit. Compare this with the V1 limit of 5 action rows.
 */
public final class ComponentView {

    /** Discord accepts at most this many components in one tree, nested components included. */
    public static final int MAX_TREE_SIZE = Message.MAX_COMPONENT_COUNT_IN_COMPONENT_TREE;

    /** Discord accepts at most this many characters of text across the whole tree. */
    public static final int MAX_TEXT_LENGTH = Message.MAX_CONTENT_LENGTH_COMPONENT_V2;

    private final List<MessageTopLevelComponent> components;

    private ComponentView(List<MessageTopLevelComponent> components) {
        this.components = components;
    }

    /**
     * Builds a view from one or more top level components.
     *
     * @throws IllegalArgumentException if a component is null, or the tree is above a Discord limit
     */
    public static ComponentView of(MessageTopLevelComponent first, MessageTopLevelComponent... rest) {
        List<MessageTopLevelComponent> all = new ArrayList<>();
        all.add(first);
        if (rest != null) {
            for (MessageTopLevelComponent c : rest) all.add(c);
        }
        return of(all);
    }

    /**
     * Builds a view from a list of top level components.
     *
     * @throws IllegalArgumentException if the list is empty, holds a null, or the tree is
     *         above a Discord limit
     */
    public static ComponentView of(List<? extends MessageTopLevelComponent> components) {
        if (components == null || components.isEmpty()) {
            throw new IllegalArgumentException("A component view holds at least one component.");
        }
        List<MessageTopLevelComponent> copy = new ArrayList<>(components.size());
        for (MessageTopLevelComponent c : components) {
            if (c == null) throw new IllegalArgumentException("A component view holds no null component.");
            copy.add(c);
        }
        long size = ComponentIterator.createStream(copy).count();
        if (size > MAX_TREE_SIZE) {
            throw new IllegalArgumentException(
                "The component tree holds " + size + " components. Discord accepts " + MAX_TREE_SIZE + ".");
        }
        int textLength = plainText(copy).length();
        if (textLength > MAX_TEXT_LENGTH) {
            throw new IllegalArgumentException(
                "The component tree holds " + textLength + " characters of text. Discord accepts "
                    + MAX_TEXT_LENGTH + ".");
        }
        return new ComponentView(List.copyOf(copy));
    }

    /** The top level components, in order. The list does not change. */
    public List<MessageTopLevelComponent> components() {
        return components;
    }

    /** The number of components in the tree, nested components included. */
    public int treeSize() {
        return (int) ComponentIterator.createStream(components).count();
    }

    /** Every text display in the tree, joined by a line break. The result can be empty. */
    public String toPlainText() {
        return plainText(components);
    }

    /**
     * The V1 view of this tree, for a hook that cannot send Components V2.
     *
     * <p>The embed holds the text of the tree. The buttons and the select menus do not
     * survive the downgrade.
     */
    public MessageEmbed toFallbackEmbed() {
        String text = toPlainText();
        return new EmbedBuilder().setDescription(text.isBlank() ? "(empty panel)" : text).build();
    }

    private static String plainText(List<? extends MessageTopLevelComponent> components) {
        return ComponentIterator.createStream(components)
            .filter(c -> c instanceof TextDisplay)
            .map(c -> ((TextDisplay) c).getContent())
            .collect(Collectors.joining("\n"));
    }
}
