package io.github.threehats.portal.interaction;

import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.channel.Channel;
import net.dv8tion.jda.api.entities.channel.attribute.ICategorizableChannel;
import net.dv8tion.jda.api.entities.channel.concrete.ThreadChannel;
import net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel;
import org.eclipse.microprofile.config.ConfigProvider;

import java.util.Set;
import java.util.stream.Collectors;

/**
 * Portal stores one world under the Discord guild id by default. An opted-in category
 * has its own settings, links and streams under "guildId/categoryId". Only the first
 * part is a Discord guild id. A thread follows the category of its parent channel.
 */
public final class WorldScope {
    private WorldScope() {}

    public static Set<String> categories() {
        return ConfigProvider.getConfig().getOptionalValues("bot.world-categories", String.class)
            .map(ids -> ids.stream().map(String::strip).collect(Collectors.toUnmodifiableSet()))
            .orElse(Set.of());
    }

    public static String categoryKey(String guildId, String categoryId) {
        return guildId + "/" + categoryId;
    }

    public static String key(String guildId, Channel channel) {
        if (channel instanceof ThreadChannel thread) channel = thread.getParentChannel();
        if (channel instanceof ICategorizableChannel child) {
            String id = child.getParentCategoryId();
            if (id != null && categories().contains(id)) return categoryKey(guildId, id);
        }
        return guildId;
    }

    public static String guildId(String key) {
        int slash = key.indexOf('/');
        return slash < 0 ? key : key.substring(0, slash);
    }

    public static String categoryId(String key) {
        int slash = key.indexOf('/');
        return slash < 0 ? null : key.substring(slash + 1);
    }

    /** Check again at post time in case a channel moved to a different world. */
    public static GuildMessageChannel channel(JDA jda, String scope, String channelId) {
        GuildMessageChannel channel = jda.getChannelById(GuildMessageChannel.class, channelId);
        if (channel == null || scope == null) return null;
        if (categories().isEmpty()) return categoryId(scope) == null ? channel : null;
        return scope.equals(key(channel.getGuild().getId(), channel)) ? channel : null;
    }
}
