package io.github.threehats.portal.bot;

import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.interaction.JdaBotButtonInteraction;
import io.github.threehats.portal.interaction.JdaBotEntitySelectInteraction;
import io.github.threehats.portal.interaction.JdaBotInteraction;
import io.github.threehats.portal.interaction.JdaBotModalInteraction;
import io.github.threehats.portal.interaction.JdaBotSelectInteraction;
import io.github.threehats.portal.interaction.WorldScope;
import io.github.threehats.portal.menu.CapabilitySearch;
import io.github.threehats.portal.sse.SseSubscriptionManager;
import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.channel.concrete.Category;
import net.dv8tion.jda.api.entities.emoji.Emoji;
import net.dv8tion.jda.api.events.channel.ChannelDeleteEvent;
import net.dv8tion.jda.api.events.guild.GuildJoinEvent;
import net.dv8tion.jda.api.events.guild.GuildLeaveEvent;
import net.dv8tion.jda.api.events.guild.UnavailableGuildLeaveEvent;
import net.dv8tion.jda.api.events.interaction.ModalInteractionEvent;
import net.dv8tion.jda.api.events.interaction.command.CommandAutoCompleteInteractionEvent;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent;
import net.dv8tion.jda.api.events.interaction.component.EntitySelectInteractionEvent;
import net.dv8tion.jda.api.events.interaction.component.StringSelectInteractionEvent;
import net.dv8tion.jda.api.events.message.MessageReceivedEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.interactions.AutoCompleteQuery;
import net.dv8tion.jda.api.interactions.callbacks.IReplyCallback;
import net.dv8tion.jda.api.interactions.commands.Command;
import org.jboss.logging.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Receives the gateway events of JDA. It gives each interaction to the
 * {@link SlashCommandRouter} and each guild message to the {@link MessageRelayService}. An
 * error that no handler answered gets a short error reply. It also closes the streams of a
 * server that the bot leaves.
 */
public class BotEventListener extends ListenerAdapter {

    private static final Logger log = Logger.getLogger(BotEventListener.class);

    /** The reaction on a chat message that a limit kept out of Foundry. */
    private static final Emoji LIMITED = Emoji.fromUnicode("\u23F3");

    private final SlashCommandRouter router;
    private final MessageRelayService messageRelay;
    private final SseSubscriptionManager streams;

    public BotEventListener(SlashCommandRouter router, MessageRelayService messageRelay,
                            SseSubscriptionManager streams) {
        this.router = router;
        this.messageRelay = messageRelay;
        this.streams = streams;
    }

    /**
     * Closes the streams of a server that the bot left. The key of the server can still read
     * the Foundry world, and nobody in that server can see or stop what the bot does with it.
     */
    @Override
    public void onGuildLeave(GuildLeaveEvent event) {
        try {
            closeStreams(event.getGuild().getId());
            log.infof("The bot left guild %s. Its streams are closed.", event.getGuild().getId());
        } catch (Exception e) {
            log.errorf(e, "Could not close the streams of guild %s", event.getGuild().getId());
        }
    }

    /**
     * Closes the streams of a server that the bot left while Discord could not reach the
     * server. JDA sends this event in place of {@link GuildLeaveEvent} for such a server.
     */
    @Override
    public void onUnavailableGuildLeave(UnavailableGuildLeaveEvent event) {
        try {
            closeStreams(event.getGuildId());
            log.infof("The bot left guild %s. Its streams are closed.", event.getGuildId());
        } catch (Exception e) {
            log.errorf(e, "Could not close the streams of guild %s", event.getGuildId());
        }
    }

    private void closeStreams(String guildId) {
        streams.unsubscribe(guildId);
        for (String id : WorldScope.categories()) streams.unsubscribe(WorldScope.categoryKey(guildId, id));
    }

    @Override
    public void onChannelDelete(ChannelDeleteEvent event) {
        if (event.getChannel() instanceof Category category) {
            streams.unsubscribe(WorldScope.categoryKey(category.getGuild().getId(), category.getId()));
        }
    }

    /** Opens the streams again when the bot comes back to a server that has them on. */
    @Override
    public void onGuildJoin(GuildJoinEvent event) {
        try {
            String guildId = event.getGuild().getId();
            streams.resubscribeGuild(guildId);
            Set<String> enabled = WorldScope.categories();
            for (Category category : event.getGuild().getCategories()) {
                if (enabled.contains(category.getId())) {
                    streams.resubscribeGuild(WorldScope.categoryKey(guildId, category.getId()));
                }
            }
        } catch (Exception e) {
            log.errorf(e, "Could not open the streams of guild %s", event.getGuild().getId());
        }
    }

    @Override
    public void onSlashCommandInteraction(SlashCommandInteractionEvent event) {
        try {
            router.route(new JdaBotInteraction(event));
        } catch (Exception e) {
            log.errorf(e, "Unhandled error in slash command /%s", event.getName());
            reportUnanswered(event, "Command failed");
        }
    }

    /**
     * Answers the autocomplete list of a slash command option.
     *
     * <p>Discord closes the request after 3 seconds and shows nothing after that, so the
     * answer goes out on this thread. The router reads the guild row and the link row, and
     * it waits for no relay call. A failure gives an empty list, which Discord shows as
     * "no options".
     *
     * <p>The Manage Server flag gives a server admin the {@code /settings} list. The router
     * reads the link and the Foundry role for every other list.
     */
    @Override
    public void onCommandAutoCompleteInteraction(CommandAutoCompleteInteractionEvent event) {
        try {
            AutoCompleteQuery focused = event.getFocusedOption();
            Member member = event.getMember();
            boolean serverAdmin = member != null
                && (member.hasPermission(Permission.MANAGE_SERVER) || member.isOwner());
            List<CapabilitySearch.Suggestion> found = router.autocomplete(
                event.getName(), focused.getName(), focused.getValue(),
                event.getGuild() == null ? null : WorldScope.key(event.getGuild().getId(), event.getChannel()),
                event.getUser().getId(), serverAdmin);
            List<Command.Choice> choices = new ArrayList<>(found.size());
            for (CapabilitySearch.Suggestion suggestion : found) {
                choices.add(new Command.Choice(suggestion.name(), suggestion.value()));
            }
            event.replyChoices(choices).queue();
        } catch (Exception e) {
            log.errorf(e, "Unhandled error in autocomplete for /%s", event.getName());
            if (!event.isAcknowledged()) {
                event.replyChoices(List.of()).queue();
            }
        }
    }

    @Override
    public void onButtonInteraction(ButtonInteractionEvent event) {
        try {
            router.routeButton(new JdaBotButtonInteraction(event));
        } catch (Exception e) {
            log.errorf(e, "Unhandled error in button %s", event.getComponentId());
            reportUnanswered(event, "Action failed");
        }
    }

    @Override
    public void onStringSelectInteraction(StringSelectInteractionEvent event) {
        try {
            router.routeSelect(new JdaBotSelectInteraction(event));
        } catch (Exception e) {
            log.errorf(e, "Unhandled error in select menu %s", event.getComponentId());
            reportUnanswered(event, "Action failed");
        }
    }

    @Override
    public void onEntitySelectInteraction(EntitySelectInteractionEvent event) {
        try {
            router.routeSelect(new JdaBotEntitySelectInteraction(event));
        } catch (Exception e) {
            log.errorf(e, "Unhandled error in entity select %s", event.getComponentId());
            reportUnanswered(event, "Action failed");
        }
    }

    @Override
    public void onModalInteraction(ModalInteractionEvent event) {
        try {
            router.routeModal(new JdaBotModalInteraction(event));
        } catch (Exception e) {
            log.errorf(e, "Unhandled error in modal %s", event.getModalId());
            reportUnanswered(event, "Action failed");
        }
    }

    /** Tells the user that the interaction failed, when nothing answered it yet. */
    private static void reportUnanswered(IReplyCallback event, String title) {
        if (!event.isAcknowledged()) {
            event.replyEmbeds(EmbedFactory.error(title, "An unexpected error occurred. Try again."))
                .setEphemeral(true).queue();
        }
    }

    @Override
    public void onMessageReceived(MessageReceivedEvent event) {
        if (event.getAuthor().isBot()) return;
        if (!event.isFromGuild()) return;

        String content = MessageRelayService.messageText(event.getMessage().getContentDisplay(),
            event.getMessage().getAttachments().stream().map(Message.Attachment::getUrl).toList());
        if (content.isEmpty()) return;

        MessageRelayService.Outcome outcome = messageRelay.submit(
            WorldScope.key(event.getGuild().getId(), event.getChannel()),
            event.getChannel().getId(),
            event.getAuthor().getId(),
            content
        );
        if (outcome == MessageRelayService.Outcome.REFUSED) {
            event.getMessage().addReaction(LIMITED).queue(null,
                error -> log.debugf("Could not mark a limited chat message: %s", error.getMessage()));
        }
    }
}
