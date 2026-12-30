package io.github.threehats.portal.interaction;

import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.events.interaction.component.StringSelectInteractionEvent;
import net.dv8tion.jda.api.modals.Modal;

import java.util.List;

public class JdaBotSelectInteraction implements BotSelectInteraction {
    private final BotGuild guild;
    private final StringSelectInteractionEvent event;
    private final JdaBotHook hook;

    public JdaBotSelectInteraction(StringSelectInteractionEvent event) {
        this.event = event;
        this.guild = JdaBotGuild.from(event);
        this.hook = new JdaBotHook(event.getHook());
    }

    public String getComponentId() { return event.getComponentId(); }
    public long interactionId() { return event.getIdLong(); }
    public String getMessageId() { return event.getMessageId(); }
    public List<String> getValues() { return event.getValues(); }
    /** Null in a direct message, which has no member. */
    public BotMember getMember() { return event.getMember() == null ? null : new JdaBotMember(event.getMember()); }

    @Override
    public BotUser getUser() { return new JdaBotUser(event.getUser()); }
    public BotGuild getGuild() { return guild; }
    public void deferEdit() { event.deferEdit().queue(); }
    public BotHook getHook() { return hook; }

    @Override
    public boolean isAcknowledged() { return event.isAcknowledged(); }

    @Override
    public void replyEphemeral(MessageEmbed embed) { event.replyEmbeds(embed).setEphemeral(true).queue(); }

    @Override
    public void openModal(Modal modal) { event.replyModal(modal).queue(); }
}
