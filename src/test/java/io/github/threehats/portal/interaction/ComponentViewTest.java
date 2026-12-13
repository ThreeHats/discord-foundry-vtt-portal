package io.github.threehats.portal.interaction;

import io.github.threehats.portal.test.ComponentData;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.components.container.Container;
import net.dv8tion.jda.api.components.separator.Separator;
import net.dv8tion.jda.api.components.textdisplay.TextDisplay;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Proves that the Components V2 path builds, captures, and stays apart from the embed path. */
class ComponentViewTest {

    private static ComponentView panel() {
        Container container = Container.of(
            TextDisplay.of("## Party"),
            Separator.createDivider(Separator.Spacing.SMALL),
            ActionRow.of(Button.primary("party:refresh", "Refresh")));
        return ComponentView.of(container);
    }

    @Test
    void buildsAContainerWithTextASeparatorAndAnActionRow() {
        ComponentView view = panel();

        assertEquals(1, view.components().size());
        assertEquals(5, view.treeSize());
        assertEquals("## Party", view.toPlainText());
    }

    @Test
    void reportsTheTreeToTheTestHarness() {
        List<ComponentData> tree = ComponentData.fromV2(panel().components());

        assertEquals(1, tree.size());
        ComponentData container = tree.get(0);
        assertEquals("container", container.type);
        assertEquals(3, container.children.size());
        assertEquals("textdisplay", container.children.get(0).type);
        assertEquals("## Party", container.children.get(0).content);
        assertEquals("separator", container.children.get(1).type);

        ComponentData row = container.children.get(2);
        assertEquals("actionrow", row.type);
        assertEquals(1, row.children.size());
        assertEquals("button", row.children.get(0).type);
        assertEquals("party:refresh", row.children.get(0).customId);
        assertEquals("Refresh", row.children.get(0).label);
    }

    @Test
    void keepsTheEmbedListEmptyWhenTheHandlerSendsATree() {
        CaptureHook hook = new CaptureHook();

        hook.sendComponents(panel()).setEphemeral(true).queue();

        assertEquals(1, hook.getCapturedV2Components().size());
        assertTrue(hook.getCapturedEmbeds().isEmpty());
        assertTrue(hook.getCapturedComponents().isEmpty());
    }

    @Test
    void anEditWinsOverASend() {
        CaptureHook hook = new CaptureHook();

        hook.sendComponents(ComponentView.of(TextDisplay.of("first"))).queue();
        hook.editComponents(ComponentView.of(TextDisplay.of("second"))).queue();

        List<ComponentData> tree = ComponentData.fromV2(hook.getCapturedV2Components());
        assertEquals(1, tree.size());
        assertEquals("second", tree.get(0).content);
    }

    @Test
    void refusesAnEmptyTree() {
        assertThrows(IllegalArgumentException.class, () -> ComponentView.of(List.of()));
    }
}
