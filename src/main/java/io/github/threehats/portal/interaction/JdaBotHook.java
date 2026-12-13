package io.github.threehats.portal.interaction;

import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.interactions.InteractionHook;
import net.dv8tion.jda.api.requests.restaction.WebhookMessageEditAction;
import net.dv8tion.jda.api.utils.FileUpload;

import java.util.List;
import java.util.function.Consumer;

public class JdaBotHook implements BotHook {
    private final InteractionHook hook;

    public JdaBotHook(InteractionHook hook) { this.hook = hook; }

    public BotHookAction sendMessageEmbeds(MessageEmbed first, MessageEmbed... rest) {
        return new JdaBotHookAction(hook.sendMessageEmbeds(first, rest));
    }
    public BotHookAction sendMessage(String message) {
        return new JdaBotHookAction(hook.sendMessage(message));
    }
    public BotHookAction sendFiles(FileUpload... files) {
        return new JdaBotHookAction(hook.sendFiles(files));
    }

    @Override
    public BotHookAction editOriginalEmbeds(MessageEmbed... embeds) {
        return new EditAction(hook.editOriginalEmbeds(embeds));
    }

    @Override
    public BotHookAction editOriginal(List<ActionRow> rows, MessageEmbed... embeds) {
        return new EditAction(hook.editOriginalComponents(rows).setEmbeds(embeds));
    }

    @Override
    public BotV2Action sendComponents(ComponentView view) {
        return new JdaBotV2Action(hook.sendMessageComponents(view.components()).useComponentsV2(true));
    }

    /**
     * Replaces the original message with a Components V2 tree.
     *
     * <p>The call sets the V2 flag, clears the embeds, and clears the content. Discord
     * refuses a V2 message that still holds an embed or content, and an edit keeps every
     * field that the request leaves out.
     */
    @Override
    public BotV2Action editComponents(ComponentView view) {
        return new JdaBotV2Action(hook.editOriginalComponents(view.components())
            .useComponentsV2(true)
            .setEmbeds(List.of())
            .setContent(""));
    }

    @Override
    public long maxFileSize() {
        Guild guild = hook.getInteraction().getGuild();
        return guild == null ? Message.MAX_FILE_SIZE : guild.getMaxFileSize();
    }

    /** Edits the original message. The embeds are already set, so {@code addEmbeds} does nothing. */
    private record EditAction(WebhookMessageEditAction<Message> action) implements BotHookAction {
        public BotHookAction addEmbeds(MessageEmbed... more) { return this; }
        public void queue() { action.queue(); }

        @Override
        public void queue(Runnable onSuccess, Consumer<Throwable> onFailure) {
            action.queue(message -> onSuccess.run(), onFailure);
        }
    }
}
