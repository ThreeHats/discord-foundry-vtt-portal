package io.github.threehats.portal.interaction;

import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.requests.restaction.WebhookMessageCreateAction;

import java.util.function.Consumer;

public class JdaBotHookAction implements BotHookAction {
    private final WebhookMessageCreateAction<Message> action;

    public JdaBotHookAction(WebhookMessageCreateAction<Message> action) { this.action = action; }

    public BotHookAction addEmbeds(MessageEmbed... embeds) { action.addEmbeds(embeds); return this; }
    public void queue() { action.queue(); }

    @Override
    public void queue(Runnable onSuccess, Consumer<Throwable> onFailure) {
        action.queue(message -> onSuccess.run(), onFailure);
    }

    @Override
    public BotHookAction addComponents(ActionRow... rows) {
        if (rows != null && rows.length > 0) action.addComponents(rows);
        return this;
    }

    @Override
    public BotHookAction setEphemeral(boolean ephemeral) {
        action.setEphemeral(ephemeral);
        return this;
    }
}
