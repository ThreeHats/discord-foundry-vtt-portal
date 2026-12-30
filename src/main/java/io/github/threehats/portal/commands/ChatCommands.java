package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.format.FoundryHtml;
import io.github.threehats.portal.format.Modals;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.service.ActiveActorService;
import io.github.threehats.portal.service.GuildContextService;
import io.github.threehats.portal.service.LinkLookup;
import io.github.threehats.portal.sse.SseSubscriptionManager;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import net.dv8tion.jda.api.EmbedBuilder;
import io.github.threehats.portal.interaction.BotHook;
import io.github.threehats.portal.interaction.BotInteraction;
import io.github.threehats.portal.format.RelayText;
import io.github.threehats.portal.menu.feed.FeedCache;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.time.Duration;

/**
 * The Foundry chat calls of the {@code /chat} hub: send, history, announce and whisper. Each
 * call carries the linked Foundry user of the reader, thus Foundry applies the permissions of
 * that user.
 */
@ApplicationScoped
public class ChatCommands {

    @Inject GuildContextService guildCtx;
    @Inject FoundryCoreClient coreClient;
    @Inject LinkLookup links;
    @Inject ActiveActorService activeActors;
    @Inject SseSubscriptionManager sseManager;

    /** How many messages History shows. */
    private static final int HISTORY_LIMIT = 10;

    /** Posts a message to the Foundry chat as the linked user. */
    public void send(BotInteraction event, String content) {
        Optional<GuildConfig> guildOpt = guildCtx.resolve(event);
        if (guildOpt.isEmpty()) return;
        GuildConfig guild = guildOpt.get();
        String foundryUserId = links.require(guild, event).orElse(null);
        if (foundryUserId == null) return;
        event.deferReply().queue();

        try {
            // No alias: the module refuses an alias from a user who is not a GM, and it writes
            // the message under the Foundry user of the claim. The character of the user is
            // the speaker. The message came from Discord, so the chat stream posts no copy.
            String html = FoundryHtml.escape(content);
            String actorUuid = speaker(guild, event);
            if (guild.personalUserId == null) sseManager.suppressNextEcho(guild.guildId, html);
            coreClient.sendChatMessage(guild, html, null, null, foundryUserId, actorUuid);
            event.getHook().sendMessageEmbeds(EmbedFactory.success("Message sent",
                "\"" + truncate(content, 200) + "\"")).queue();
        } catch (Exception e) {
            String msg = RelayText.reasonOr(e, "The bot could not send the message.");
            event.getHook().sendMessageEmbeds(EmbedFactory.error("Send failed", msg)).queue();
        }
    }

    /** The character of the user, or null. A failed read gives no speaker, not a failed send. */
    private String speaker(GuildConfig guild, BotInteraction event) {
        try {
            return activeActors.uuid(guild, GuildContextService.discordUserId(event));
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * Sends the last messages of the Foundry chat that one user can read, as a private
     * message. The caller acknowledges the interaction before the call.
     *
     * @param foundryUserId the verified Foundry user of the reader
     */
    public void history(GuildConfig guild, String foundryUserId, BotHook hook) {
        try {
            JsonNode response = coreClient.getChatHistory(guild, HISTORY_LIMIT, foundryUserId);
            JsonNode messages = response.path("data").path("messages");

            EmbedBuilder eb = EmbedFactory.base("Chat history", EmbedFactory.COLOR_NORMAL);
            if (!messages.isArray() || messages.isEmpty()) {
                eb.setDescription("No recent messages.");
            } else {
                StringBuilder sb = new StringBuilder();
                for (JsonNode msg : messages) {
                    String speaker = speakerOf(msg);
                    // The body arrives as HTML. One row holds one line, thus the row uses the
                    // one-line form of the converter.
                    String text = FoundryHtml.toPlainLine(EmbedFactory.text(msg, "content", ""), 150);
                    // A roll message carries its label in "flavor", for example "Savage
                    // Attacks" or "Dexterity Check". Without it a row reads as a bare number.
                    String flavor = FoundryHtml.toPlainLine(EmbedFactory.text(msg, "flavor", ""), 60);
                    if (text.isEmpty() && flavor.isEmpty()) {
                        continue;
                    }
                    sb.append("**").append(speaker).append("**: ");
                    if (!flavor.isEmpty()) {
                        sb.append("*").append(flavor).append("*");
                        if (!text.isEmpty()) sb.append(" — ");
                    }
                    sb.append(text).append("\n");
                }
                eb.setDescription(sb.length() > 0 ? sb.toString() : "No messages.");
            }
            hook.sendEphemeral(eb.build());
        } catch (Exception e) {
            String msg = RelayText.reasonOr(e, "The bot could not read the chat history.");
            hook.sendEphemeral(EmbedFactory.error("History failed", msg));
        }
    }

    /**
     * Posts a message in bold as the Game Master. The caller tests that the user is a
     * Foundry GM.
     */
    public void announce(BotInteraction event, String content) {
        Optional<GuildConfig> guildOpt = guildCtx.resolve(event);
        if (guildOpt.isEmpty()) return;
        GuildConfig guild = guildOpt.get();

        // The claim goes with the alias. The Foundry module refuses an alias from a claimed
        // user who is not a GM, thus a Discord admin who is only a player in the world can no
        // longer speak as the Game Master. A call with no claim would skip that check.
        String foundryUserId = links.require(guild, event).orElse(null);
        if (foundryUserId == null) return;
        event.deferReply().queue();

        try {
            coreClient.sendChatMessage(guild, "<strong>" + FoundryHtml.escape(content) + "</strong>", null,
                "Game Master", foundryUserId);
            event.getHook().sendMessageEmbeds(EmbedFactory.success("Announced",
                "\"" + truncate(content, 200) + "\"")).queue();
        } catch (Exception e) {
            String msg = RelayText.reasonOr(e, "The bot could not send the announcement.");
            event.getHook().sendMessageEmbeds(EmbedFactory.error("Announce failed", msg)).queue();
        }
    }

    /**
     * Whispers a message to one Foundry user.
     *
     * @param toUser the Foundry user id or name
     */
    public void whisper(BotInteraction event, String toUser, String content) {
        Optional<GuildConfig> guildOpt = guildCtx.resolve(event);
        if (guildOpt.isEmpty()) return;
        GuildConfig guild = guildOpt.get();
        String foundryUserId = links.require(guild, event).orElse(null);
        if (foundryUserId == null) return;
        event.deferReply().queue();

        // Foundry stores a whisper as a list of user ids. The panel select already sends
        // one, and a typed name arrives here too, so both are resolved before the send.
        List<JsonNode> users = coreClient.usersOrEmpty(guild);
        JsonNode target = findUser(users, toUser);
        if (target == null) {
            event.getHook().sendMessageEmbeds(EmbedFactory.error("No such player",
                "This world has no user named **" + HubNavigation.echo(toUser) + "**. " + names(users))).queue();
            return;
        }
        String targetName = EmbedFactory.text(target, "name", toUser);

        try {
            coreClient.sendChatMessage(guild, FoundryHtml.escape(content), EmbedFactory.text(target, "id", toUser),
                null, foundryUserId);
            event.getHook().sendMessageEmbeds(EmbedFactory.success("Whisper sent",
                "Whisper to **" + targetName + "**: \"" + truncate(content, 150) + "\"")).queue();
        } catch (Exception e) {
            String msg = RelayText.reasonOr(e, "The bot could not send the whisper.");
            event.getHook().sendMessageEmbeds(EmbedFactory.error("Whisper failed", msg)).queue();
        }
    }

    // ---------------------------------------------------------- whisper targets

    /** How long the whisper list of one world stays readable. */
    private static final Duration WHISPER_TTL = Duration.ofMinutes(5);

    private static final FeedCache<List<Modals.Choice>> WHISPER_TARGETS = new FeedCache<>(WHISPER_TTL);

    /**
     * The Foundry users a whisper can reach, for the select of the Whisper modal.
     *
     * <p>The option value is the user id, which is what Foundry stores in the whisper list.
     * An empty list means the world did not answer, and the panel then asks for a name. The
     * list holds every user, thus the panel cuts it for a select.
     *
     * <p>The key holds the world, thus a change of the world never gives the users of the
     * old world.
     */
    public List<Modals.Choice> whisperTargets(GuildConfig guild) {
        if (guild == null || guild.guildId == null) {
            return List.of();
        }
        List<Modals.Choice> targets = WHISPER_TARGETS.get(guild.guildId + "|" + guild.clientId,
            () -> readWhisperTargets(guild));
        return targets == null ? List.of() : targets;
    }

    /**
     * The same list, with no store in front of it, or null when the world gives no user.
     *
     * <p>The Whisper button opens a modal, and a modal must be the first answer to an
     * interaction. The handler therefore cannot acknowledge the click and read the list
     * after, thus a good answer stays in the store for {@link #WHISPER_TTL}. The store does
     * not keep null, thus the next click reads a world that did not answer again.
     */
    private List<Modals.Choice> readWhisperTargets(GuildConfig guild) {
        List<Modals.Choice> out = new ArrayList<>();
        for (JsonNode user : coreClient.usersOrEmpty(guild)) {
            String id = EmbedFactory.text(user, "id", null);
            String name = EmbedFactory.text(user, "name", null);
            if (id == null || id.isBlank() || name == null || name.isBlank()) {
                continue;
            }
            out.add(Modals.Choice.of(id, name));
        }
        return out.isEmpty() ? null : out;
    }

    /** The user with this id or name. The name match ignores case. */
    private static JsonNode findUser(List<JsonNode> users, String target) {
        if (target == null || target.isBlank()) {
            return null;
        }
        String wanted = target.trim();
        for (JsonNode user : users) {
            if (wanted.equals(EmbedFactory.text(user, "id", null))) {
                return user;
            }
        }
        for (JsonNode user : users) {
            if (wanted.equalsIgnoreCase(EmbedFactory.text(user, "name", null))) {
                return user;
            }
        }
        return null;
    }

    /** Names the users the world has, so a wrong name does not end the attempt. */
    private static String names(List<JsonNode> users) {
        StringBuilder sb = new StringBuilder();
        for (JsonNode user : users) {
            String name = EmbedFactory.text(user, "name", null);
            if (name == null || name.isBlank()) {
                continue;
            }
            sb.append(sb.length() == 0 ? "The users are: " : ", ").append(name);
        }
        return sb.length() == 0 ? "The bot could not read the user list of the world." : sb.toString() + ".";
    }

    /**
     * Who said one message.
     *
     * <p>The bot reads three sources in order. A message from a character carries the
     * character in {@code speaker.alias}. A message from a user carries no alias, and the
     * name is in {@code author.name}. The bot does not read {@code speaker.actor}, because
     * it holds a document id and not a name.
     */
    private static String speakerOf(JsonNode msg) {
        String alias = EmbedFactory.text(msg.path("speaker"), "alias", null);
        if (alias != null && !alias.isBlank()) {
            return alias;
        }
        String author = EmbedFactory.text(msg.path("author"), "name", null);
        return author == null || author.isBlank() ? "Unknown" : author;
    }

    private String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() > max ? s.substring(0, max - 1) + "…" : s;
    }
}
