package io.github.threehats.portal.interaction;

import net.dv8tion.jda.api.components.MessageTopLevelComponent;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.modals.Modal;

import java.util.List;

public class TestBotSelectInteraction implements BotSelectInteraction {
    private final String componentId;
    private final List<String> values;
    private final String userId;
    private final String guildId;
    private final boolean gm;
    private final CaptureHook captureHook;
    private Modal capturedModal;
    private String messageId = "message";

    public TestBotSelectInteraction(String componentId, List<String> values,
                                    String userId, String guildId, boolean gm) {
        this.componentId = componentId;
        this.values = values != null ? values : List.of();
        this.userId = userId;
        this.captureHook = new CaptureHook(userId);
        this.guildId = guildId;
        this.gm = gm;
    }

    public String getComponentId() { return componentId; }
    public List<String> getValues() { return values; }

    public String getMessageId() { return messageId; }

    public TestBotSelectInteraction withMessageId(String messageId) {
        this.messageId = messageId;
        return this;
    }

    public BotMember getMember() { return new TestBotMember(userId, gm); }

    public BotGuild getGuild() { return () -> guildId; }

    public void deferEdit() { answer("deferEdit"); }

    /** Discord takes one first answer. The double keeps which one the handler gave. */
    private String firstAnswer;

    /** Refuses a second first answer, as JDA does. */
    private void answer(String kind) {
        if (firstAnswer != null) {
            throw new IllegalStateException("This interaction has its first answer already: " + firstAnswer);
        }
        firstAnswer = kind;
    }

    /** The first answer: "deferEdit", "deferReply", "modal" or "reply". Null when the handler gave none. */
    public String getFirstAnswer() { return firstAnswer; }

    @Override
    public boolean isAcknowledged() { return firstAnswer != null; }

    @Override
    public void replyEphemeral(MessageEmbed embed) {
        answer("reply");
        captureHook.sendEphemeral(embed);
    }

    public BotHook getHook() { return captureHook; }

    @Override
    public void openModal(Modal modal) {
        answer("modal");
        this.capturedModal = modal;
    }

    public Modal getCapturedModal() { return capturedModal; }

    public List<MessageEmbed> getCapturedEmbeds() { return captureHook.getCapturedEmbeds(); }
    public List<MessageEmbed> getCapturedEditedEmbeds() { return captureHook.getCapturedEditedEmbeds(); }
    public List<String> getCapturedMessages() { return captureHook.getCapturedMessages(); }
    public List<ActionRow> getCapturedComponents() { return captureHook.getCapturedComponents(); }

    /** The Components V2 tree that the handler produced, or an empty list when it used embeds. */
    public List<MessageTopLevelComponent> getCapturedV2Components() { return captureHook.getCapturedV2Components(); }
}
