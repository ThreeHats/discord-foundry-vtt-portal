package io.github.threehats.portal.interaction;

import net.dv8tion.jda.api.requests.restaction.interactions.ReplyCallbackAction;

public class JdaBotReplyAction implements BotReplyAction {
    private final ReplyCallbackAction action;

    public JdaBotReplyAction(ReplyCallbackAction action) { this.action = action; }

    public BotReplyAction setEphemeral(boolean ephemeral) { action.setEphemeral(ephemeral); return this; }
    public void queue() { action.queue(); }
}
