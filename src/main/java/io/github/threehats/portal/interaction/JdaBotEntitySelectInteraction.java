package io.github.threehats.portal.interaction;

import net.dv8tion.jda.api.entities.Mentions;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.events.interaction.component.EntitySelectInteractionEvent;
import net.dv8tion.jda.api.modals.Modal;

import java.util.ArrayList;
import java.util.List;

/**
 * Adapts an entity select (channel/user/role picker) onto {@link BotSelectInteraction}
 * so string and entity selects flow through one code path. {@code getValues} returns
 * the selected entities' snowflake ids as strings.
 */
public class JdaBotEntitySelectInteraction implements BotSelectInteraction {
    private final BotGuild guild;
    private final EntitySelectInteractionEvent event;
    private final JdaBotHook hook;

    public JdaBotEntitySelectInteraction(EntitySelectInteractionEvent event) {
        this.event = event;
        this.guild = JdaBotGuild.from(event);
        this.hook = new JdaBotHook(event.getHook());
    }

    public String getComponentId() { return event.getComponentId(); }
    public String getMessageId() { return event.getMessageId(); }

    public List<String> getValues() {
        Mentions m = event.getMentions();
        List<String> ids = new ArrayList<>();
        m.getChannels().forEach(c -> ids.add(c.getId()));
        m.getUsers().forEach(u -> ids.add(u.getId()));
        m.getRoles().forEach(r -> ids.add(r.getId()));
        return ids;
    }

    public BotMember getMember() { return event.getMember() == null ? null : new JdaBotMember(event.getMember()); }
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
