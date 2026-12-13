package io.github.threehats.portal.interaction;

public interface BotReplyAction {
    BotReplyAction setEphemeral(boolean ephemeral);
    void queue();
}
