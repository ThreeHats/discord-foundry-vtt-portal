package io.github.threehats.portal.interaction;

import net.dv8tion.jda.api.components.MessageTopLevelComponent;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.entities.MessageEmbed;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class TestBotModalInteraction implements BotModalInteraction {
    private final String modalId;
    private final Map<String, List<String>> values;
    private final String userId;
    private final String guildId;
    private final boolean gm;
    private final CaptureHook captureHook;
    private final Map<String, List<AttachmentInput.Attachment>> attachments = new LinkedHashMap<>();

    public TestBotModalInteraction(String modalId, Map<String, String> values,
                                   String userId, String guildId, boolean gm) {
        this(modalId, values, null, userId, guildId, gm);
    }

    /**
     * Builds a modal interaction that also carries multi select answers.
     *
     * @param values one value for each text field or single select
     * @param multiValues every value for each multi select. An entry here replaces the
     *        entry of the same name in {@code values}.
     */
    public TestBotModalInteraction(String modalId, Map<String, String> values,
                                   Map<String, List<String>> multiValues,
                                   String userId, String guildId, boolean gm) {
        this.modalId = modalId;
        Map<String, List<String>> merged = new LinkedHashMap<>();
        if (values != null) {
            values.forEach((k, v) -> merged.put(k, v == null ? List.of() : List.of(v)));
        }
        if (multiValues != null) {
            multiValues.forEach((k, v) -> merged.put(k, v == null ? List.of() : List.copyOf(v)));
        }
        this.values = merged;
        this.userId = userId;
        this.captureHook = new CaptureHook(userId);
        this.guildId = guildId;
        this.gm = gm;
    }

    /** The files of each file field, by field name. */
    public TestBotModalInteraction withAttachments(Map<String, List<AttachmentInput.Attachment>> attachments) {
        if (attachments != null) this.attachments.putAll(attachments);
        return this;
    }

    @Override
    public List<AttachmentInput.Attachment> getAttachments(String fieldId) {
        return attachments.getOrDefault(fieldId, List.of());
    }

    public String getModalId() { return modalId; }

    public String getValue(String fieldId) {
        List<String> picked = values.get(fieldId);
        return picked == null || picked.isEmpty() ? null : picked.get(0);
    }

    @Override
    public List<String> getValues(String fieldId) {
        List<String> picked = values.get(fieldId);
        return picked == null ? List.of() : new ArrayList<>(picked);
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

    @Override
    public void deferReply(boolean ephemeral) { answer("deferReply"); }

    public BotHook getHook() { return captureHook; }

    public List<MessageEmbed> getCapturedEmbeds() { return captureHook.getCapturedEmbeds(); }
    public List<MessageEmbed> getCapturedEditedEmbeds() { return captureHook.getCapturedEditedEmbeds(); }
    public List<String> getCapturedMessages() { return captureHook.getCapturedMessages(); }
    public List<ActionRow> getCapturedComponents() { return captureHook.getCapturedComponents(); }

    /** The Components V2 tree that the handler produced, or an empty list when it used embeds. */
    public List<MessageTopLevelComponent> getCapturedV2Components() { return captureHook.getCapturedV2Components(); }
}
