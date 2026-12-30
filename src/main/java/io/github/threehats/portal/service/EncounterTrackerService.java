package io.github.threehats.portal.service;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.bot.DiscordBotService;
import io.github.threehats.portal.format.EncounterEmbeds;
import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.format.Pings;
import io.github.threehats.portal.interaction.WorldScope;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel;
import net.dv8tion.jda.api.exceptions.ErrorResponseException;
import net.dv8tion.jda.api.requests.ErrorResponse;
import net.dv8tion.jda.api.utils.messages.MessageCreateBuilder;
import net.dv8tion.jda.api.utils.messages.MessageEditBuilder;
import org.jboss.logging.Logger;

import java.util.function.Predicate;

/**
 * Keeps the encounter message in the encounter channel of a guild. It posts the roster when an
 * encounter starts, edits it on each turn and shows the round count when the encounter ends.
 * When a stream opens while an encounter runs, it posts the roster of that encounter, if the
 * channel does not have it.
 *
 * <p>The encounter of an event is the GM view. Each roster that this class posts is the
 * public view of it: no hidden combatant, and hit points for a player character only.
 */
@ApplicationScoped
public class EncounterTrackerService {

    private static final Logger log = Logger.getLogger(EncounterTrackerService.class);

    @Inject GuildConfigRepository guildConfigRepo;

    @Inject DiscordBotService botService;

    /**
     * Posts the roster of a new encounter. The method has no transaction of its own: the
     * clear of the old message id must be in the database before the post goes out.
     */
    public void onEncounterStart(GuildConfig guild, JsonNode encounter) {
        GuildMessageChannel channel = encounterChannel(guild);
        if (channel == null) return;

        // The bot can miss the end of an encounter while its stream is down. Without the clear
        // of the old message id, the turns of the new encounter edit the message of the old one
        // until the new id is stored.
        //
        // The read of a stream that opens can post the roster a moment before the start event
        // of the same encounter comes. Then the row has the id already, and this post stays out.
        String id = encounterId(encounter);
        if (!show(guild, id, cfg -> id != null && id.equals(cfg.encounterId))) return;

        post(guild, channel, encounter, "Encounter started");
    }

    /**
     * Posts the roster of an encounter that runs when the stream of a guild opens. A stream
     * opens when the bot starts and after each loss of the connection. The channel gets no
     * second post for an encounter that has its message already.
     *
     * <p>The post has no ping. The turn started before the stream opened, and the bot cannot
     * know that the player got no ping for it.
     *
     * @param encounter one entry of the encounter list in the GM view. It has no
     *                  {@code playerOwned} field, thus the post shows no hit points. The next
     *                  turn event adds the hit points of the player characters.
     */
    public void onStreamOpen(GuildConfig guild, JsonNode encounter) {
        GuildMessageChannel channel = encounterChannel(guild);
        String id = encounterId(encounter);
        // With no id the bot cannot know if the stored message is the message of this encounter.
        if (channel == null || id == null) return;

        // An encounter with an id and no message is one whose post failed or did not finish.
        if (!show(guild, id, cfg -> id.equals(cfg.encounterId) && cfg.encounterMessageId != null)) return;

        log.infof("An encounter of guild %s runs and has no message. The bot posts it", guild.guildId);
        post(guild, channel, encounter, title(encounter));
    }

    private GuildMessageChannel encounterChannel(GuildConfig guild) {
        if (guild.encounterChannelId == null || botService.getJda() == null) return null;
        return WorldScope.channel(botService.getJda(), guild.guildId, guild.encounterChannelId);
    }

    /**
     * Stores an encounter as the one that the tracker shows, with no message yet. The change
     * is in the database when the method returns.
     *
     * @param shown tells from the stored row that the channel has this encounter already
     * @return false when the row is gone or the channel has the encounter, thus no post is necessary
     */
    private boolean show(GuildConfig guild, String encounterId, Predicate<GuildConfig> shown) {
        return guildConfigRepo.inTransaction(() -> {
            GuildConfig cfg = guildConfigRepo.findById(guild.guildId);
            if (cfg == null || shown.test(cfg)) return false;
            cfg.encounterId = encounterId;
            cfg.encounterMessageId = null;
            return true;
        });
    }

    private void post(GuildConfig guild, GuildMessageChannel channel, JsonNode encounter, String title) {
        // The encounter is the GM view, and every member of the channel reads the post.
        MessageEmbed embed = EncounterEmbeds.roster(EncounterEmbeds.publicView(encounter), title).build();
        channel.sendMessageEmbeds(embed).queue(
            msg -> guildConfigRepo.saveEncounterMessageId(guild.guildId, msg.getId()),
            err -> log.warnf("Could not post the encounter embed: %s", err.getMessage()));
    }

    /** The Foundry id of an encounter: {@code encounterId} in an event, {@code id} in a list entry. */
    private static String encounterId(JsonNode encounter) {
        String id = encounter.path("encounterId").asText(encounter.path("id").asText(""));
        return id.isBlank() || id.length() > GuildConfig.ENCOUNTER_ID_MAX ? null : id;
    }

    private static String title(JsonNode encounter) {
        int round = encounter.path("round").asInt(0);
        return round > 0 ? "Encounter — Round " + round : "Encounter";
    }

    @Transactional
    public void onEncounterEnd(GuildConfig guild, int rounds) {
        if (botService.getJda() == null) return;
        GuildConfig cfg = guildConfigRepo.findById(guild.guildId);
        if (cfg == null) return;

        if (cfg.encounterChannelId != null && cfg.encounterMessageId != null) {
            GuildMessageChannel channel = WorldScope.channel(botService.getJda(), cfg.guildId, cfg.encounterChannelId);
            if (channel != null) {
                MessageEmbed endEmbed = EmbedFactory.base("Encounter ended", EmbedFactory.COLOR_NORMAL)
                    .setDescription("Encounter ended after **" + rounds + "** round" + (rounds == 1 ? "" : "s") + ".")
                    .build();
                channel.editMessageById(cfg.encounterMessageId,
                    new MessageEditBuilder().setContent("").setEmbeds(endEmbed).build()
                ).queue(
                    success -> {},
                    err -> log.warnf("Could not edit encounter embed: %s", err.getMessage())
                );
            }
        }
        cfg.encounterId = null;
        guildConfigRepo.clearEncounterMessageId(guild.guildId);
    }

    @Transactional
    public void updateEncounterEmbed(GuildConfig guild, JsonNode encounter, String linkedUserId) {
        if (botService.getJda() == null) return;
        GuildConfig cfg = guildConfigRepo.findById(guild.guildId);
        if (cfg == null || cfg.encounterChannelId == null) return;

        GuildMessageChannel channel = WorldScope.channel(botService.getJda(), cfg.guildId, cfg.encounterChannelId);
        if (channel == null) return;

        MessageEmbed embed = EncounterEmbeds.roster(EncounterEmbeds.publicView(encounter), title(encounter)).build();
        String content = linkedUserId != null ? Pings.mention(linkedUserId) : "";

        if (cfg.encounterMessageId == null) {
            // The JDA callback of the post is still pending, thus the message ID has no value yet.
            // Skip this update. The post shows the correct initial state already.
            // The next turn event arrives after the callback completes, and edits the message from there.
            log.debugf("Guild %s has no encounter message. No turn update", guild.guildId);
            return;
        }
        log.debugf("Editing encounter message %s for guild %s", cfg.encounterMessageId, guild.guildId);
        channel.editMessageById(cfg.encounterMessageId,
            Pings.onlyLinked(new MessageEditBuilder().setContent(content).setEmbeds(embed), linkedUserId).build()
        ).queue(
            success -> {},
            err -> {
                if (!isUnknownMessage(err)) {
                    log.warnf("Could not update encounter embed: %s", err.getMessage());
                    return;
                }
                // Someone deleted the tracker message. The id goes first, thus the next turn
                // does not also post, and then the roster goes out as a new message.
                log.infof("The encounter message of guild %s is gone. The bot posts it again", guild.guildId);
                guildConfigRepo.clearEncounterMessageId(guild.guildId);
                channel.sendMessage(
                    Pings.onlyLinked(new MessageCreateBuilder().setContent(content).setEmbeds(embed), linkedUserId).build()
                ).queue(
                    msg -> guildConfigRepo.saveEncounterMessageId(guild.guildId, msg.getId()),
                    again -> log.warnf("Could not post the encounter embed again: %s", again.getMessage())
                );
            }
        );
    }

    private static boolean isUnknownMessage(Throwable error) {
        return error instanceof ErrorResponseException response
            && response.getErrorResponse() == ErrorResponse.UNKNOWN_MESSAGE;
    }
}
