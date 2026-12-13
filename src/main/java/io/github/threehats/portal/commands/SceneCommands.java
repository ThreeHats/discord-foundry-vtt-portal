package io.github.threehats.portal.commands;

import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.format.RelayText;
import io.github.threehats.portal.format.Texts;
import io.github.threehats.portal.interaction.BotHookAction;
import io.github.threehats.portal.interaction.BotInteraction;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.relay.FoundrySceneClient;
import io.github.threehats.portal.service.GuildContextService;
import io.github.threehats.portal.service.LinkLookup;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import net.dv8tion.jda.api.utils.FileUpload;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/** The scene map of the {@code /world} hub. */
@ApplicationScoped
public class SceneCommands {

    @Inject GuildContextService guildCtx;
    @Inject FoundrySceneClient sceneClient;
    @Inject LinkLookup links;

    /**
     * Sends the map of one scene to the reader alone.
     *
     * <p>The {@code /world} hub calls this. The image comes at the default size and through
     * the eyes of the reader.
     *
     * @param sceneId the scene, or null or blank for the active scene
     */
    public void showScene(BotInteraction event, String sceneId) {
        Optional<GuildConfig> guildOpt = guildCtx.resolve(event);
        if (guildOpt.isEmpty()) return;
        GuildConfig guild = guildOpt.get();

        // Without a userId the module renders with the vision of the GM: hidden tokens and
        // no fog. Thus every render carries the Foundry user of the reader.
        Optional<String> viewer = links.require(guild, event);
        if (viewer.isEmpty()) return;

        // The image shows what one Foundry user can see, which can be more than the channel
        // can see. Thus the image goes only to the caller.
        event.deferReply(true).queue();

        Map<String, String> params = new HashMap<>();
        params.put("userId", viewer.get());
        if (sceneId != null && !sceneId.isBlank()) params.put("sceneId", sceneId);

        try {
            FoundrySceneClient.SceneImage image = sceneClient.getSceneImage(guild, params);
            // Discord refuses a file above the limit of the server, and the reader then gets
            // no answer at all.
            long limit = event.getHook().maxFileSize();
            if (limit > 0 && image.bytes().length > limit) {
                event.getHook().sendEphemeral(EmbedFactory.error("View the scene",
                    "The image of the scene is " + (image.bytes().length / 1024) + " kB. This server accepts "
                        + (limit / 1024) + " kB."));
                return;
            }
            BotHookAction reply = event.getHook().sendFiles(FileUpload.fromData(image.bytes(), "scene.png"));
            if (image.offscreen()) {
                reply.addEmbeds(EmbedFactory.base(null, EmbedFactory.COLOR_WARN)
                    .setDescription(Texts.OFFSCREEN_SCENE).build());
            }
            reply.setEphemeral(true).queue();
        } catch (Exception e) {
            String msg = RelayText.reasonOr(e, "The bot could not render the scene.");
            event.getHook().sendEphemeral(EmbedFactory.error("View the scene", msg));
        }
    }
}
