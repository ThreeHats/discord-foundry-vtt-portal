package io.github.threehats.portal.service;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.bot.DiscordBotService;
import io.github.threehats.portal.format.CharacterSheetBuilder;
import io.github.threehats.portal.interaction.WorldScope;
import io.github.threehats.portal.persistence.ActorMessageRepository;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.persistence.UserMapping;
import io.github.threehats.portal.relay.FoundryDnd5eClient;
import io.vertx.core.Vertx;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel;
import net.dv8tion.jda.api.exceptions.ErrorResponseException;
import net.dv8tion.jda.api.requests.ErrorResponse;
import org.jboss.logging.Logger;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Keeps one sheet message in the actor channel for each character of a linked player: the
 * active character of the player, and each character that the player owns.
 * Actor events from the relay edit the message, with a short delay that groups rapid events.
 */
@ApplicationScoped
public class ActorSheetService {

    private static final Logger log = Logger.getLogger(ActorSheetService.class);

    @Inject Vertx vertx;
    @Inject GuildConfigRepository guildConfigRepo;
    @Inject ActorMessageRepository actorMessageRepo;
    @Inject FoundryDnd5eClient dnd5eClient;

    @Inject DiscordBotService botService;
    @Inject ActiveActorService activeActors;

    /** The pending Vert.x timer ID for each "guildId:actorUuid" key. The timer debounces the updates. */
    final Map<String, Long> pendingTimers = new ConcurrentHashMap<>();

    /**
     * The actors that have an update in flight, by "guildId:actorUuid" key. The value is true
     * when an event arrived during the update. Two updates that run together both find no
     * message and both send one, thus an actor has one update at a time.
     */
    final Map<String, Boolean> inFlight = new ConcurrentHashMap<>();

    /**
     * Schedules a sheet update for the actor. Each new event cancels the timer of the
     * previous event, thus rapid events cause only one update.
     * This method is safe to call from the Vert.x event loop.
     */
    public void scheduleUpdate(GuildConfig guild, String actorUuid) {
        String key = guild.guildId + ":" + actorUuid;
        Long existing = pendingTimers.remove(key);
        if (existing != null) vertx.cancelTimer(existing);

        long timerId = vertx.setTimer(400, id -> {
            // The entry is of use only while the timer waits. An entry that stays holds one
            // key for each actor that had an event, for the life of the process.
            pendingTimers.remove(key, id);
            vertx.executeBlocking(() -> {
                update(guild, actorUuid);
                return null;
            }, false).onFailure(e ->
                log.warnf("Failed to update actor sheet for %s: %s", actorUuid, e.getMessage())
            );
        });
        pendingTimers.put(key, timerId);
    }

    /**
     * Runs one update of the actor, or leaves the work to the update that runs.
     *
     * <p>An update that runs when an event arrives runs one more time at its end, because its
     * relay read can be older than the event. The thread of the event does not wait. Thus one
     * actor holds one thread at most, and a slow relay of one guild does not delay an actor
     * of a different guild.
     */
    void update(GuildConfig guild, String actorUuid) {
        String key = guild.guildId + ":" + actorUuid;
        if (inFlight.merge(key, Boolean.FALSE, (running, event) -> Boolean.TRUE)) return;
        try {
            do {
                flushUpdate(guild, actorUuid);
            } while (hasNewEvent(key));
        } catch (RuntimeException | Error e) {
            // An event that arrived during the failed update still needs its update. The timer
            // gives it one, and the failure goes to the caller.
            if (Boolean.TRUE.equals(inFlight.remove(key))) scheduleUpdate(guild, actorUuid);
            throw e;
        }
    }

    /** True when an event arrived during the update. If not, the update of the actor ends. */
    private boolean hasNewEvent(String key) {
        return inFlight.compute(key, (k, event) -> Boolean.TRUE.equals(event) ? Boolean.FALSE : null) != null;
    }

    /**
     * What one update reads from the database.
     *
     * @param channelId     the actor channel of the guild
     * @param foundryUserId the Foundry user of the player, which is the claim of the sheet read
     * @param messageId     the sheet message of the actor, or null when the table has none
     */
    record Target(String channelId, String foundryUserId, String messageId) {}

    /**
     * Reads where the sheet of the actor goes.
     *
     * <p>Only this part of an update has a transaction. A transaction holds a database
     * connection, and the relay reads and the Discord calls can wait for a long time. Thus
     * the caller finds the player, which can need a relay read, before this call.
     *
     * @param foundryUserId the Foundry user of the player of the actor
     * @return the target, or null when the actor gets no sheet message
     */
    @Transactional
    Target target(GuildConfig guild, String actorUuid, String foundryUserId) {
        GuildConfig cfg = guildConfigRepo.findById(guild.guildId);
        if (cfg == null || cfg.actorChannelId == null) return null;

        String messageId = actorMessageRepo.findByGuildAndActor(guild.guildId, actorUuid)
            .map(message -> message.messageId).orElse(null);
        return new Target(cfg.actorChannelId, foundryUserId, messageId);
    }

    /**
     * Edits the sheet message of the actor, or sends one when the channel has none.
     *
     * <p>The Discord calls block, because the next update must not start before the message
     * id is in the table. The caller is a worker thread.
     */
    void flushUpdate(GuildConfig guild, String actorUuid) {
        if (botService.getJda() == null) return;
        // Only the sheets of the characters of linked players
        Optional<UserMapping> player = activeActors.playerOf(guild, actorUuid);
        if (player.isEmpty()) return;
        Target target = target(guild, actorUuid, player.get().foundryUserId);
        if (target == null) return;

        GuildMessageChannel channel = WorldScope.channel(botService.getJda(), guild.guildId, target.channelId());
        if (channel == null) return;

        JsonNode actorResponse;
        try {
            actorResponse = dnd5eClient.getActorDetails(guild, actorUuid, target.foundryUserId());
        } catch (Exception e) {
            log.warnf("Failed to get actor details for %s: %s", actorUuid, e.getMessage());
            return;
        }

        JsonNode actorData = actorResponse.path("data");
        if (actorData.isMissingNode()) actorData = actorResponse;

        if (target.messageId() != null) {
            try {
                channel.editMessageById(target.messageId(),
                    CharacterSheetBuilder.buildEdit(actorData, actorUuid)).complete();
                return;
            } catch (RuntimeException e) {
                if (!isUnknownMessage(e)) {
                    log.warnf("Could not edit actor sheet message: %s", e.getMessage());
                    return;
                }
                // A moderator deleted the message, or the GM set a different actor channel
                // and the id belongs to the old channel. The actor gets a new message.
            }
        }
        try {
            String messageId = channel.sendMessage(CharacterSheetBuilder.buildCreate(actorData, actorUuid))
                .complete().getId();
            actorMessageRepo.upsertMessageId(guild.guildId, actorUuid, messageId);
        } catch (RuntimeException e) {
            log.warnf("Could not send actor sheet message: %s", e.getMessage());
        }
    }

    private static boolean isUnknownMessage(RuntimeException e) {
        return e instanceof ErrorResponseException error
            && error.getErrorResponse() == ErrorResponse.UNKNOWN_MESSAGE;
    }
}
