package io.github.threehats.portal.interaction;

public class NoOpBotReplyAction implements BotReplyAction {
    public BotReplyAction setEphemeral(boolean ephemeral) { return this; }
    public void queue() {}
}
