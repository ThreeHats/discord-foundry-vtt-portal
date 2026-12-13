package io.github.threehats.portal.interaction;

import net.dv8tion.jda.api.components.MessageTopLevelComponent;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.modals.Modal;

import java.util.List;
import java.util.Map;

public class TestBotInteraction implements BotInteraction {
    private final String command;
    private final String userId;
    private final String guildId;
    private final boolean gm;
    private final Map<String, String> options;
    private final CaptureHook captureHook;
    private Modal capturedModal;
    private Boolean deferredEphemeral;

    public TestBotInteraction(String command, String userId, String guildId, boolean gm,
                              Map<String, String> options) {
        this.command = command;
        this.userId = userId;
        this.captureHook = new CaptureHook(userId);
        this.guildId = guildId;
        this.gm = gm;
        this.options = options != null ? options : Map.of();
    }

    public String getName() { return command; }

    public BotMember getMember() { return new TestBotMember(userId, gm); }

    public BotUser getUser() { return getMember().getUser(); }

    public BotGuild getGuild() {
        return new BotGuild() {
            public String getId() { return guildId; }
        };
    }

    public BotChannel getChannel() {
        return () -> "test-channel-id";
    }

    public BotOption getOption(String name) {
        String value = options.get(name);
        return value == null ? null : new TestBotOption(value);
    }

    public BotReplyAction deferReply() { return deferReply(false); }
    /** Throws on a second call, as JDA does for an interaction that it already acknowledged. */
    public BotReplyAction deferReply(boolean ephemeral) {
        if (deferredEphemeral != null) {
            throw new IllegalStateException("This interaction has already been acknowledged or replied to");
        }
        deferredEphemeral = ephemeral;
        return new NoOpBotReplyAction();
    }

    /** True when the command deferred a private reply, false for a public one, null when it did not defer. */
    public Boolean getDeferredEphemeral() { return deferredEphemeral; }
    public BotReplyAction reply(MessageEmbed embed) {
        return CaptureHook.replyAction(captureHook.sendMessageEmbeds(embed));
    }

    public BotHook getHook() { return captureHook; }

    @Override
    public boolean replyModal(Modal modal) {
        this.capturedModal = modal;
        return true;
    }

    /** The modal that the command opened, or null. */
    public Modal getCapturedModal() { return capturedModal; }

    public boolean isAcknowledged() { return deferredEphemeral != null; }

    public List<MessageEmbed> getCapturedEmbeds() { return captureHook.getCapturedEmbeds(); }

    /** The embeds of an edit. A command that deferred a reply writes its answer there. */
    public List<MessageEmbed> getCapturedEditedEmbeds() { return captureHook.getCapturedEditedEmbeds(); }
    public List<String> getCapturedMessages() { return captureHook.getCapturedMessages(); }
    public List<String> getCapturedFileNames() { return captureHook.getCapturedFileNames(); }
    public List<ActionRow> getCapturedComponents() { return captureHook.getCapturedComponents(); }

    /** The Components V2 tree that the handler produced, or an empty list when it used embeds. */
    public List<MessageTopLevelComponent> getCapturedV2Components() { return captureHook.getCapturedV2Components(); }
}
