package io.github.threehats.portal.config;

import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;
import io.smallrye.config.WithName;

import java.util.List;
import java.util.Optional;

/**
 * The settings of the bot, read from the application properties and the environment: the
 * Discord token, the default relay, the key cipher, the chat limits and the upload limits.
 */
@ConfigMapping(prefix = "")
public interface BotConfig {

    @WithName("discord.bot.token")
    String discordToken();

    @WithName("relay.default.url")
    @WithDefault("https://foundryrestapi.com")
    String defaultRelayUrl();

    /** Public hosts that the bot may reach over plain http. Empty means the host of {@link #defaultRelayUrl()}, if that URL uses plain http. */
    @WithName("bot.relay.url-allowlist")
    Optional<List<String>> relayUrlAllowlist();

    /** Allowed server names and optional server:world mappings for the relay client list. */
    @WithName("bot.foundry-servers")
    Optional<List<String>> foundryServers();

    @WithName("relay.http.connect-timeout-ms")
    @WithDefault("10000")
    long connectTimeoutMs();

    @WithName("relay.http.read-timeout-ms")
    @WithDefault("30000")
    long readTimeoutMs();

    /** 64 hex characters. The key that encrypts the stored relay keys. */
    @WithName("bot.credentials.encryption-key")
    Optional<String> credentialsEncryptionKey();

    /** Chat relay messages that one Discord user can send in one window. 0 means no limit. */
    @WithName("bot.chat-relay.user-limit")
    @WithDefault("5")
    int chatRelayUserLimit();

    /** Chat relay messages that one guild can send in one window. 0 means no limit. */
    @WithName("bot.chat-relay.guild-limit")
    @WithDefault("20")
    int chatRelayGuildLimit();

    @WithName("bot.chat-relay.window-seconds")
    @WithDefault("10")
    int chatRelayWindowSeconds();

    @WithName("bot.test.mode")
    @WithDefault("false")
    boolean testMode();

    /**
     * Starts JDA in test mode too. The test endpoint then drives the handlers while the
     * streams post to the real channels. The setting has no effect when test mode is off.
     */
    @WithName("bot.test.live-discord")
    @WithDefault("false")
    boolean testLiveDiscord();

    /** True when test mode keeps JDA off. */
    default boolean discordOff() {
        return testMode() && !testLiveDiscord();
    }

    /**
     * The Foundry folder that takes the files of Discord users. The bot adds the world id
     * as the last folder. The source is always the Foundry data folder.
     */
    @WithName("bot.upload.folder")
    @WithDefault("discord-uploads")
    String uploadFolder();

    /** The largest file in MB that the bot uploads. The relay limit can make it smaller. */
    @WithName("bot.upload.max-mb")
    @WithDefault("500")
    int uploadMaxMb();

    /** Uploads the missing icons of the set as application emojis at start-up. */
    @WithName("bot.emoji.upload")
    @WithDefault("true")
    boolean emojiUpload();
}
