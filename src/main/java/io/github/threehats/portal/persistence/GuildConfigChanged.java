package io.github.threehats.portal.persistence;

/**
 * Fired when the stored settings of a guild change. Caches of guild settings drop that guild.
 *
 * @param relayChanged true when the change stored a pairing: the relay or its key can be
 *                     different. False for a change that keeps the relay, such as a channel
 *                     or the scope list
 */
public record GuildConfigChanged(String guildId, boolean relayChanged) {}
