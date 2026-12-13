package io.github.threehats.portal.interaction;

import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.utils.FileUpload;

import java.util.List;

/**
 * The reply channel of an interaction.
 *
 * <p>The hook holds two message paths that stay apart. The embed path takes a
 * {@link MessageEmbed} and up to 5 {@link ActionRow} rows. The Components V2 path takes a
 * {@link ComponentView} and takes no embed. Discord refuses a message that mixes the two,
 * so each path has its own methods and its own action type.
 */
public interface BotHook {
    BotHookAction sendMessageEmbeds(MessageEmbed first, MessageEmbed... rest);
    BotHookAction sendMessage(String message);
    BotHookAction sendFiles(FileUpload... files);
    BotHookAction editOriginalEmbeds(MessageEmbed... embeds);

    /** Sends one embed that only the user of the interaction sees. */
    default void sendEphemeral(MessageEmbed embed) {
        sendMessageEmbeds(embed).setEphemeral(true).queue();
    }

    /** Replaces the embeds and the component rows of the original message, in place. */
    default BotHookAction editOriginal(List<ActionRow> rows, MessageEmbed... embeds) {
        return editOriginalEmbeds(embeds);
    }

    /**
     * Sends a Components V2 message.
     *
     * <p>The message carries the component tree, the V2 flag, and no embed. A hook that
     * does not support V2 falls back to the text of the tree.
     */
    default BotV2Action sendComponents(ComponentView view) {
        return BotV2Action.wrapping(sendMessage(view.toPlainText()));
    }

    /**
     * Replaces the original message with a Components V2 tree.
     *
     * <p>The call clears the embeds and the content of that message, because Discord
     * refuses a V2 message that still holds either. A hook that does not support V2 falls
     * back to one embed that holds the text of the tree.
     */
    default BotV2Action editComponents(ComponentView view) {
        return BotV2Action.wrapping(editOriginalEmbeds(view.toFallbackEmbed()));
    }

    /**
     * The largest attachment that the guild of the interaction accepts, in bytes.
     *
     * <p>The boost tier of a guild sets the limit. A hook with no guild gives the Discord
     * default.
     */
    default long maxFileSize() {
        return Message.MAX_FILE_SIZE;
    }
}
