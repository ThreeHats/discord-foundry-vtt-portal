package io.github.threehats.portal.interaction;

public interface BotOption {
    String getAsString();
    int getAsInt();
    boolean getAsBoolean();
    BotUser getAsUser();
    String getAsChannelId();
}
