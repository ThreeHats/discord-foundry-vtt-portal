package io.github.threehats.portal.interaction;

import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.modals.Modal;

public interface BotButtonInteraction {
    String getComponentId();
    BotMember getMember();
    BotGuild getGuild();
    /** Acknowledges the interaction and enters edit mode (no new message). */
    void deferEdit();
    BotHook getHook();

    /**
     * True when the interaction has its first answer: a defer, a modal or a reply.
     *
     * <p>Discord holds a hook message until the first answer exists. The default is true,
     * for an implementation that has no such rule.
     */
    default boolean isAcknowledged() { return true; }

    /**
     * Gives one card that only the user sees as the first answer. Use it only when
     * {@link #isAcknowledged} is false. After the first answer, use the hook.
     */
    default void replyEphemeral(MessageEmbed embed) { getHook().sendEphemeral(embed); }

    default BotUser getUser() {
        BotMember m = getMember();
        return m == null ? null : m.getUser();
    }

    /** Opens a modal as the direct response to this click. This does not work together with deferEdit. */
    default void openModal(Modal modal) {}
}
