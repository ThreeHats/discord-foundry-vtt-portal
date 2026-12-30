package io.github.threehats.portal.service;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.bot.DiscordBotService;
import io.github.threehats.portal.format.Pings;
import io.github.threehats.portal.format.Texts;
import io.github.threehats.portal.interaction.WorldScope;
import io.github.threehats.portal.menu.feed.FeedCache;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.FoundrySceneClient;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.control.ActivateRequestContext;
import jakarta.inject.Inject;
import net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel;
import net.dv8tion.jda.api.utils.FileUpload;
import net.dv8tion.jda.api.utils.messages.MessageEditBuilder;
import org.jboss.logging.Logger;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Posts each new scene to the scene channel.
 *
 * <p>Players can read that channel. Thus the image shows the vision of the party: the bot
 * selects the tokens whose actor a Foundry user with role 1 or 2 owns. A render with no
 * selection shows the vision of the GM, with hidden tokens and no fog. Thus, when the scene
 * has no party token, the bot posts the scene name and no image.
 */
@ApplicationScoped
public class SceneChannelService {

    private static final Logger log = Logger.getLogger(SceneChannelService.class);

    private static final int PLAYER = 1;
    private static final int TRUSTED = 2;
    /** The search applies its limit before the owner filter. 500 is the maximum of the module. */
    private static final int OWNED_ACTOR_LIMIT = 500;

    /**
     * The key binding and the player ids of a world.
     *
     * @param keyBound true when the key is bound to a Foundry user
     * @param ids      the Foundry users with role 1 or 2, empty when {@code keyBound}
     */
    private record Players(boolean keyBound, List<String> ids) {}

    /** Each scene change needs both. They change seldom, thus one read serves a minute. */
    private final FeedCache<Players> playerCache = new FeedCache<>(Duration.ofSeconds(60));

    @Inject GuildConfigRepository guildConfigRepo;
    @Inject FoundrySceneClient sceneClient;
    @Inject FoundryCoreClient coreClient;

    @Inject DiscordBotService botService;

    /**
     * Posts the scene, or edits the scene message.
     *
     * <p>The method has no database transaction. The relay reads and the render can take
     * longer than a transaction can, and a connection of the pool must not wait for them.
     */
    @ActivateRequestContext
    public void onSceneActivated(GuildConfig guild, String sceneId, String sceneName) {
        if (botService.getJda() == null) return;
        GuildConfig cfg = guildConfigRepo.findById(guild.guildId);
        if (cfg == null || cfg.sceneChannelId == null) return;

        GuildMessageChannel channel = WorldScope.channel(botService.getJda(), cfg.guildId, cfg.sceneChannelId);
        if (channel == null) return;

        FoundrySceneClient.SceneImage image = partyImage(guild, sceneId);
        byte[] imageBytes = image == null ? null : image.bytes();
        String caption = caption(sceneName, image);

        if (cfg.sceneMessageId != null) {
            channel.editMessageById(cfg.sceneMessageId,
                Pings.onlyLinked(new MessageEditBuilder().setContent(caption).setAttachments(files(imageBytes))).build()
            ).queue(
                success -> {},
                err -> {
                    log.warnf("Could not edit scene message %s: %s — reposting", cfg.sceneMessageId, err.getMessage());
                    Pings.onlyLinked(channel.sendMessage(caption)).addFiles(files(imageBytes))
                        .queue(msg -> guildConfigRepo.saveSceneMessageId(guild.guildId, msg.getId()));
                }
            );
        } else {
            Pings.onlyLinked(channel.sendMessage(caption)).addFiles(files(imageBytes))
                .queue(msg -> guildConfigRepo.saveSceneMessageId(guild.guildId, msg.getId()));
        }
    }

    /** The text above the scene image. An offscreen render gets a second line that says what it lacks. */
    static String caption(String sceneName, FoundrySceneClient.SceneImage image) {
        String caption = "Scene: **" + sceneName + "**";
        if (image != null && image.offscreen()) caption += "\n-# " + Texts.OFFSCREEN_SCENE;
        return caption;
    }

    private static List<FileUpload> files(byte[] imageBytes) {
        return imageBytes == null ? List.of() : List.of(FileUpload.fromData(imageBytes, "scene.jpeg"));
    }

    /**
     * The scene through the vision of the party, or null when the bot posts only the name.
     *
     * <p>The image call names the scene that the token ids come from. When the canvas of the
     * GM shows a different scene, the module renders that scene offscreen, with no tokens and
     * no fog, and the caption says so. A failed read gives null, thus the caption goes out with
     * no image.
     *
     * @param sceneId the scene that became active, or null for the active scene
     */
    FoundrySceneClient.SceneImage partyImage(GuildConfig guild, String sceneId) {
        try {
            Optional<String> tokens = partyTokens(guild, sceneId);
            if (tokens.isEmpty()) return null;
            Map<String, String> params = new HashMap<>(FoundrySceneClient.sceneParams(sceneId));
            params.put("format", "jpeg");
            params.put("quality", "0.75");
            params.put("viewport", "true");
            params.put("tokens", tokens.get());
            return sceneClient.getSceneImage(guild, params);
        } catch (RuntimeException e) {
            log.warnf("No scene image for guild %s: %s", guild.guildId, e.getMessage());
            return null;
        }
    }

    /**
     * The ids of the tokens on the scene whose actor a player owns, joined with commas.
     *
     * <p>The relay drops {@code tokens} for a key that is bound to a Foundry user, and the
     * render then shows the vision of that user. Thus such a key gives empty.
     */
    Optional<String> partyTokens(GuildConfig guild, String sceneId) {
        Players players = playerCache.get(guild.guildId + "|" + guild.clientId, () -> readPlayers(guild));
        if (players.keyBound()) {
            log.infof("The key of guild %s is bound to a Foundry user, thus the scene channel shows no image",
                guild.guildId);
            return Optional.empty();
        }

        Set<String> partyActors = new HashSet<>();
        for (String userId : players.ids()) {
            for (JsonNode actor : coreClient.getOwnedActors(guild, userId, OWNED_ACTOR_LIMIT).path("results")) {
                String id = actor.path("id").asText("");
                if (!id.isBlank()) partyActors.add(id);
            }
        }

        List<String> tokens = new ArrayList<>();
        for (JsonNode token : sceneClient.getScene(guild, sceneId).path("tokens")) {
            String id = token.path("_id").asText("");
            if (!id.isBlank() && partyActors.contains(token.path("actorId").asText(""))) {
                tokens.add(id);
            }
        }
        if (tokens.isEmpty()) {
            log.infof("The scene of guild %s has no party token, thus the scene channel shows no image",
                guild.guildId);
            return Optional.empty();
        }
        return Optional.of(String.join(",", tokens));
    }

    /** Reads the key binding and, for a key with no binding, the player ids. */
    private Players readPlayers(GuildConfig guild) {
        JsonNode binding = coreClient.getKeyInfo(guild).path("userBinding");
        if (!binding.isMissingNode() && !binding.isNull()) return new Players(true, List.of());
        return new Players(false, playerIds(guild));
    }

    /** The Foundry users with role 1 or 2. */
    private List<String> playerIds(GuildConfig guild) {
        List<String> out = new ArrayList<>();
        for (JsonNode user : coreClient.getUsers(guild)) {
            int role = user.path("role").asInt(-1);
            String id = user.path("id").asText("");
            if ((role == PLAYER || role == TRUSTED) && !id.isBlank()) out.add(id);
        }
        return out;
    }
}
