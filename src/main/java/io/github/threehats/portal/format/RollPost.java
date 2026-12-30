package io.github.threehats.portal.format;

import io.github.threehats.portal.interaction.BotHook;
import io.github.threehats.portal.interaction.WorldScope;
import io.github.threehats.portal.persistence.GuildConfig;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel;

/**
 * Puts the card of a roll that a command made in one place only.
 *
 * <p>When the roll stream is open, the stream posts every public roll to the roll channel,
 * thus the command posts no second card there and the reader gets the card as a private
 * reply. The stream posts no gm, blind or self roll, and a deleted roll channel gets no card,
 * thus the private reply is the only place where the reader sees such a result. A roll
 * channel with no open stream gets the card from the command, and the reader gets a private
 * pointer to it. With no roll channel, the card is the public reply. That rule is the same
 * for every path, thus the card sets its flag also on a hook that makes follow-ups private.
 */
public final class RollPost {

    private RollPost() {}

    /** True when the roll stream posts the card, thus the roll must make a Foundry chat message. */
    public static boolean streamPosts(GuildConfig guild) {
        return guild.sseEnabled && guild.rollChannelId != null && !guild.rollChannelId.isBlank();
    }

    /** True when the reply to the reader is private. A command defers with this flag. */
    public static boolean privateReply(GuildConfig guild, JDA jda) {
        return guild.personalUserId != null || streamPosts(guild) || rollChannel(guild, jda) != null;
    }

    /** Writes the card where the server wants it. */
    public static void postOrReply(GuildConfig guild, JDA jda, MessageEmbed embed, BotHook hook) {
        if (guild.personalUserId != null || streamPosts(guild)) {
            hook.sendEphemeral(embed);
            return;
        }
        GuildMessageChannel channel = rollChannel(guild, jda);
        if (channel == null) {
            hook.sendMessageEmbeds(embed).setEphemeral(false).queue();
            return;
        }
        // Foundry made the roll, thus the reader must get the card. When the bot cannot
        // write to the roll channel, the card is the private reply.
        try {
            channel.sendMessageEmbeds(embed).queue(null, failure -> hook.sendEphemeral(embed));
        } catch (RuntimeException e) {
            hook.sendEphemeral(embed);
            return;
        }
        hook.sendMessage("The result is in <#" + guild.rollChannelId + ">.").setEphemeral(true).queue();
    }

    /** The roll channel. It can be a text channel, a thread, an announcement channel or the chat of a voice channel. */
    private static GuildMessageChannel rollChannel(GuildConfig guild, JDA jda) {
        if (guild.rollChannelId == null || guild.rollChannelId.isBlank()) return null;
        try {
            return WorldScope.channel(jda, guild.guildId, guild.rollChannelId);
        } catch (RuntimeException e) {
            return null;
        }
    }
}
