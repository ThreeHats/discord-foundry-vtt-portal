package io.github.threehats.portal.interaction;

import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.interactions.commands.OptionMapping;
import net.dv8tion.jda.api.modals.Modal;

public class JdaBotInteraction implements BotInteraction {
    private final BotGuild guild;
    private final SlashCommandInteractionEvent event;
    private final BotHook hook;

    public JdaBotInteraction(SlashCommandInteractionEvent event) {
        this.event = event;
        this.guild = JdaBotGuild.from(event);
        this.hook = new JdaBotHook(event.getHook());
    }

    public String getName() { return event.getName(); }

    public BotMember getMember() {
        return event.getMember() == null ? null : new JdaBotMember(event.getMember());
    }
    public BotUser getUser() { return new JdaBotUser(event.getUser()); }
    public BotGuild getGuild() {
        return guild;
    }
    public BotChannel getChannel() {
        return () -> event.getChannel().getId();
    }

    public BotOption getOption(String name) {
        OptionMapping opt = event.getOption(name);
        return opt == null ? null : new JdaBotOption(opt);
    }

    public BotReplyAction deferReply() { return new JdaBotReplyAction(event.deferReply()); }
    public BotReplyAction deferReply(boolean ephemeral) { return new JdaBotReplyAction(event.deferReply(ephemeral)); }
    public BotReplyAction reply(MessageEmbed embed) { return new JdaBotReplyAction(event.replyEmbeds(embed)); }

    public BotHook getHook() { return hook; }

    /** Opens the modal as the direct answer to the command. */
    @Override
    public boolean replyModal(Modal modal) {
        event.replyModal(modal).queue();
        return true;
    }

    public boolean isAcknowledged() { return event.isAcknowledged(); }
}
