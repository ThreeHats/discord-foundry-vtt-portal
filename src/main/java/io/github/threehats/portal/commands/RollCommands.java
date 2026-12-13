package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.bot.DiscordBotService;
import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.format.RelayText;
import io.github.threehats.portal.format.RollFormatter;
import io.github.threehats.portal.format.RollPost;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.service.GuildContextService;
import io.github.threehats.portal.service.LinkLookup;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import io.github.threehats.portal.interaction.BotInteraction;
import net.dv8tion.jda.api.JDA;
import org.jboss.logging.Logger;

import java.util.Optional;

/** The {@code /roll formula:} command. */
@ApplicationScoped
public class RollCommands {

    @Inject GuildContextService guildCtx;
    @Inject LinkLookup links;
    @Inject FoundryCoreClient coreClient;
    @Inject DiscordBotService botService;

    private static final Logger log = Logger.getLogger(RollCommands.class);

    /**
     * Rolls a formula for the linked Foundry user. The roll makes a Foundry chat message only
     * when the roll stream posts the card. See {@link RollPost}.
     *
     * <p>The reply is public when the guild has no roll channel, and the bot must choose that
     * before the roll. A refusal of the world then shows in the public reply too.
     */
    public void handleRoll(BotInteraction event) {
        Optional<GuildConfig> guildOpt = guildCtx.resolve(event);
        if (guildOpt.isEmpty()) return;
        GuildConfig guild = guildOpt.get();
        Optional<String> foundryUserId = links.require(guild, event);
        if (foundryUserId.isEmpty()) return;
        JDA jda = botService.getJda();
        event.deferReply(RollPost.privateReply(guild, jda)).queue();

        String formula = event.getOption("formula").getAsString();

        JsonNode result;
        try {
            result = coreClient.roll(guild, formula, null, RollPost.streamPosts(guild), foundryUserId.get());
        } catch (RuntimeException e) {
            // A formula that Foundry refuses is an error of the user. A failure with no text
            // for a reader goes to the router, which logs it with an error id.
            String reason = RelayText.reason(e);
            if (reason == null) throw e;
            log.debugf("Guild %s: the world refused a roll: %s", guild.guildId, reason);
            event.getHook().sendMessageEmbeds(EmbedFactory.error("Roll failed", reason)).queue();
            return;
        }
        String name = event.getMember() != null ? event.getMember().getEffectiveName() : null;
        RollPost.postOrReply(guild, jda, RollFormatter.formatRoll(result.path("data"), formula, name), event.getHook());
    }
}
