package io.github.threehats.portal.menu.render;

import io.github.threehats.portal.capability.RenderKind;
import io.github.threehats.portal.menu.MenuIds;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.buttons.Button;

/**
 * The one entry point of the renderers.
 *
 * <p>The overlay names a renderer per capability. The executor reads that name, and this
 * class turns it into a card. Every branch answers, and an unknown answer shape falls
 * through to {@link RawRenderer}, so nothing that the relay sends leaves the user with an
 * empty screen.
 */
public final class Renderers {

    private Renderers() {}

    /**
     * Renders one answer.
     *
     * @param kind  the renderer that the overlay names
     * @param input the answer and its heading
     */
    public static RenderResult render(RenderKind kind, RenderInput input) {
        RenderKind safe = kind == null ? RenderKind.RAW : kind;
        return switch (safe) {
            case ROLL -> RollRenderer.render(input.json(), input.title(), input.subject());
            case ENTITY -> EntityRenderer.render(input.json(), input.title(), input.gm());
            case LIST -> ListRenderer.render(ListRenderer.rowsFrom(input.json()), input.page(),
                input.title() == null ? "Results" : input.title(), input.token());
            case STATUS -> StatusRenderer.render(input.json(),
                input.title() == null ? "Done" : input.title());
            case IMAGE -> ImageRenderer.render(input.bytes(), input.filename(), input.title(),
                input.uploadLimit());
            case ROLL_REQUEST -> RollRequestRenderer.render(input.json(), input.title());
            case PROMPT -> PromptRenderer.render(input.json(), input.title());
            case FILE -> FileRenderer.render(input.json(), input.title(), input.uploadLimit());
            case WORLD_INFO -> WorldInfoRenderer.render(input.json(), input.title());
            case TIME -> TimeRenderer.render(input.json(), input.title());
            case DISTANCE -> DistanceRenderer.render(input.json(), input.title());
            case CONCENTRATION -> ConcentrationRenderer.render(input.json(), input.title(), input.subject());
            case RAW -> RawRenderer.render(input.json(), input.title());
        };
    }

    /** The longest text that a button label holds. */
    public static final int MAX_BUTTON_LABEL = Button.LABEL_MAX_LENGTH;

    /**
     * The row of the button that runs a follow-up capability on an answer.
     *
     * @param token the state token that names the follow-up capability and its value
     * @param label the text of the button
     */
    public static ActionRow followUp(String token, String label) {
        String text = EmbedLimits.trim(label, MAX_BUTTON_LABEL);
        return ActionRow.of(Button.primary(MenuIds.of(MenuIds.FOLLOW_UP, token), text));
    }
}
