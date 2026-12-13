package io.github.threehats.portal.menu;

import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.interaction.BotInteraction;
import io.github.threehats.portal.interaction.BotModalInteraction;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.modals.Modal;

/**
 * Marks which kind of interaction opened the form of a hub control.
 *
 * <p>Discord takes {@code DEFERRED_UPDATE_MESSAGE} as the answer to a modal only when a
 * component opened that modal. A modal that a slash command opened must get a deferred reply
 * instead, and {@code deferEdit} on it fails with HTTP 400. The handler then writes through a
 * hook that Discord never saw acknowledged, and the user reads "This interaction failed".
 *
 * <p>Every hub control opens the same form from a button and from an {@code action} choice of
 * {@code /do} or of the hub command. The modal that comes back carries no record of its
 * source, thus the id carries one. The mark is a suffix, so the {@code chat:} and
 * {@code sheet:} prefixes that route a modal still read the same.
 *
 * <p>{@link Navigator} solves the same problem for a capability form with
 * {@link MenuIds#COMMAND_FORM_MODAL}. This class is that rule for the controls a hub owns.
 * {@link #askOrButton} is the answer of a control whose interaction cannot open a form.
 */
public final class LocalModals {

    private LocalModals() {}

    /** The suffix of a modal that a slash command opened. */
    private static final String COMMAND_MARK = "!cmd";

    /**
     * The id to give a modal, marked when a command opens it.
     *
     * @param actionId the control id, such as {@code chat:send}
     * @param event    the interaction that opens the form
     */
    public static String id(String actionId, BotInteraction event) {
        return event != null && event.fromComponent() ? actionId : actionId + COMMAND_MARK;
    }

    /** The control id, with any mark removed. */
    public static String actionId(String modalId) {
        if (modalId == null) return null;
        return modalId.endsWith(COMMAND_MARK)
                ? modalId.substring(0, modalId.length() - COMMAND_MARK.length())
                : modalId;
    }

    /**
     * Gives the modal the first answer that Discord accepts for it.
     *
     * <p>Call this before any follow-up. A command form gets a private deferred reply, and a
     * component form edits the panel that opened it.
     *
     * @return true when the form came from a command, thus the answer is a new private
     *         message and not an edit of a panel
     */
    public static boolean acknowledge(BotModalInteraction event) {
        if (event.getModalId() != null && event.getModalId().endsWith(COMMAND_MARK)) {
            event.deferReply(true);
            return true;
        }
        event.deferEdit();
        return false;
    }

    /**
     * Opens the form of a control, or leaves a button that opens it.
     *
     * <p>Discord takes a modal only as the first answer to an interaction. An interaction
     * that cannot open one gets a private message with one button. The click on that button
     * is a first answer of its own, thus it opens the form.
     *
     * @param title    the title of the message and the label of the button
     * @param buttonId the id that brings the click back to the same control
     */
    public static void askOrButton(BotInteraction event, String title, Modal modal, String buttonId) {
        if (event.replyModal(modal)) return;
        event.deferReply(true).queue();
        event.getHook().sendMessageEmbeds(
                EmbedFactory.base(title, EmbedFactory.COLOR_NORMAL)
                    .setDescription("Choose the button to fill in the form.").build())
            .addComponents(ActionRow.of(Button.primary(buttonId, title)))
            .setEphemeral(true)
            .queue();
    }
}
