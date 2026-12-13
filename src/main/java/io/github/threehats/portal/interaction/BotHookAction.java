package io.github.threehats.portal.interaction;

import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.entities.MessageEmbed;

import java.util.function.Consumer;

/**
 * A pending message on the embed path.
 *
 * <p>The action carries embeds and action rows. It carries no Components V2 tree, because
 * Discord refuses a message that holds both. {@link BotHook#sendComponents} starts the V2
 * path and gives a {@link BotV2Action}, which in turn carries no embed.
 */
public interface BotHookAction {
    BotHookAction addEmbeds(MessageEmbed... embeds);
    void queue();

    /**
     * Sends the message, and then calls one of the two callbacks.
     *
     * <p>The send is asynchronous, thus a failure does not come back as an exception from
     * {@link #queue()}. Use this method when the caller must act on a failed send.
     */
    default void queue(Runnable onSuccess, Consumer<Throwable> onFailure) {
        try {
            queue();
        } catch (RuntimeException e) {
            onFailure.accept(e);
            return;
        }
        onSuccess.run();
    }

    /** Attaches component rows (select menus, buttons). Discord accepts at most 5 rows. */
    default BotHookAction addComponents(ActionRow... rows) {
        return this;
    }

    default BotHookAction setEphemeral(boolean ephemeral) {
        return this;
    }
}
