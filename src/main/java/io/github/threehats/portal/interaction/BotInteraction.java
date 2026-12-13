package io.github.threehats.portal.interaction;

import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.modals.Modal;

public interface BotInteraction {
    String getName();

    BotMember getMember();
    BotUser getUser();
    BotGuild getGuild();
    BotChannel getChannel();

    BotOption getOption(String name);

    BotReplyAction deferReply();
    BotReplyAction deferReply(boolean ephemeral);
    BotReplyAction reply(MessageEmbed embed);

    BotHook getHook();

    /**
     * Sends one card that only the user sees. The call works before and after a defer: it
     * replies when the interaction has no answer yet, and it sends a follow-up otherwise.
     */
    default void replyPrivately(MessageEmbed embed) {
        if (isAcknowledged()) {
            getHook().sendEphemeral(embed);
        } else {
            reply(embed).setEphemeral(true).queue();
        }
    }

    /**
     * Answers the command with a modal.
     *
     * <p>Discord takes a modal only as the first answer to a command, so the caller must not
     * defer first. The answer is false when this interaction cannot open one, and the caller
     * then falls back to a panel with a button that opens the modal.
     */
    default boolean replyModal(Modal modal) {
        return false;
    }

    boolean isAcknowledged();

    /**
     * True when a component started this interaction, rather than a slash command.
     *
     * <p>Discord takes {@code DEFERRED_UPDATE_MESSAGE} as the answer to a modal only when a
     * component opened that modal. A modal that a command opened must get a deferred reply.
     * A handler that opens the same modal on both paths reads this to choose.
     */
    default boolean fromComponent() {
        return false;
    }
}
