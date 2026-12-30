package io.github.threehats.portal.interaction;

import net.dv8tion.jda.api.components.Component;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.events.interaction.ModalInteractionEvent;
import net.dv8tion.jda.api.interactions.modals.ModalMapping;

import java.util.List;

public class JdaBotModalInteraction implements BotModalInteraction {
    private final BotGuild guild;
    private final ModalInteractionEvent event;
    private final JdaBotHook hook;

    public JdaBotModalInteraction(ModalInteractionEvent event) {
        this.event = event;
        this.guild = JdaBotGuild.from(event);
        this.hook = new JdaBotHook(event.getHook());
    }

    public String getModalId() { return event.getModalId(); }

    /**
     * Reads one value.
     *
     * <p>JDA throws when the code asks a select menu for a plain string. Therefore the
     * method looks at the component type first, and it gives the first picked value of a
     * select menu.
     */
    public String getValue(String fieldId) {
        ModalMapping m = event.getValue(fieldId);
        if (m == null) return null;
        Component.Type type = m.getType();
        if (type == Component.Type.TEXT_INPUT) return m.getAsString();
        if (type == Component.Type.STRING_SELECT || type.isEntitySelectMenu()) {
            List<String> values = m.getAsStringList();
            return values.isEmpty() ? null : values.get(0);
        }
        return null;
    }

    @Override
    public List<String> getValues(String fieldId) {
        ModalMapping m = event.getValue(fieldId);
        if (m == null) return List.of();
        Component.Type type = m.getType();
        if (type == Component.Type.STRING_SELECT || type.isEntitySelectMenu()) return m.getAsStringList();
        if (type == Component.Type.TEXT_INPUT) {
            String value = m.getAsString();
            return value == null || value.isEmpty() ? List.of() : List.of(value);
        }
        return List.of();
    }

    @Override
    public List<AttachmentInput.Attachment> getAttachments(String fieldId) {
        ModalMapping m = event.getValue(fieldId);
        if (m == null || m.getType() != Component.Type.FILE_UPLOAD) return List.of();
        return m.getAsAttachmentList().stream()
            .map(a -> new AttachmentInput.Attachment(a.getUrl(), a.getFileName(), a.getContentType(), a.getSize()))
            .toList();
    }

    public BotMember getMember() { return event.getMember() == null ? null : new JdaBotMember(event.getMember()); }
    public BotGuild getGuild() { return guild; }
    public void deferEdit() { event.deferEdit().queue(); }

    @Override
    public void deferReply(boolean ephemeral) { event.deferReply(ephemeral).queue(); }
    public BotHook getHook() { return hook; }

    @Override
    public boolean isAcknowledged() { return event.isAcknowledged(); }

    @Override
    public void replyEphemeral(MessageEmbed embed) { event.replyEmbeds(embed).setEphemeral(true).queue(); }
}
