package io.github.threehats.portal.service;

import io.github.threehats.portal.capability.CallerLink;
import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.interaction.BotInteraction;
import io.github.threehats.portal.persistence.GuildConfig;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.util.Optional;

/**
 * The Foundry user id that a hand-written handler sends as its {@code userId}.
 *
 * <p>The Foundry module runs in a GM browser and skips its permission checks for a call with
 * no {@code userId}. Thus this id is what lowers the authority of a call to the user's own.
 *
 * <p>Only a verified link of the current world counts. A GM link whose Foundry user now has
 * role 3 or 4 does not count. A user with no link costs one database read and no relay call.
 */
@ApplicationScoped
public class LinkLookup {

    @Inject GuildContextService guildCtx;

    /**
     * The Foundry user id of the user who started the interaction. Without a valid link, the
     * method answers privately and returns empty. It works before and after a defer.
     */
    public Optional<String> require(GuildConfig guild, BotInteraction event) {
        String discordUserId = GuildContextService.discordUserId(event);
        Optional<CallerLink> link = guildCtx.callerLink(guild, discordUserId, true);
        if (link.isPresent() && link.get().valid()) {
            return Optional.of(link.get().foundryUserId());
        }
        event.replyPrivately(EmbedFactory.error("No link",
            guildCtx.linkRefusal(guild, discordUserId, link.orElse(null))));
        return Optional.empty();
    }

    /**
     * The Foundry user id of the user who started the interaction, or empty. Unlike
     * {@link #require}, the method sends no answer.
     */
    public Optional<String> findCaller(GuildConfig guild, BotInteraction event) {
        return find(guild, GuildContextService.discordUserId(event));
    }

    /**
     * The Foundry user id of a Discord user, with no answer and no wait for a role read. Use
     * this for another member, for example the target of a GM command.
     */
    public Optional<String> find(GuildConfig guild, String discordUserId) {
        return guildCtx.callerLink(guild, discordUserId, false)
            .filter(CallerLink::valid)
            .map(CallerLink::foundryUserId);
    }
}
