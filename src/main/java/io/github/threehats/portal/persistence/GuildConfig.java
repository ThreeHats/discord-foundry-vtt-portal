package io.github.threehats.portal.persistence;

import io.github.threehats.portal.service.KeyCipher;
import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import org.hibernate.annotations.DynamicUpdate;

import java.util.Objects;

/**
 * The stored settings of a guild or one of its configured categories.
 *
 * <p>An update writes only the columns that changed. Settings changes and stream threads
 * change different columns of the same row at the same time, and an update of each column
 * would write an old value over the change of the other transaction.
 */
@Entity
@DynamicUpdate
@Table(name = "guild_config")
public class GuildConfig extends PanacheEntityBase {

    /** Set only on a private interaction copy, never on a stored guild configuration. */
    @Transient
    public String personalUserId;

    @Id
    @Column(name = "guild_id", length = 41)
    public String guildId;

    @Column(name = "relay_url", nullable = false, length = 512)
    public String relayUrl;

    /** The relay key as {@link KeyCipher} stores it. Read it with {@link #apiKey(KeyCipher)}. */
    @Column(name = "api_key", nullable = false, length = 256)
    String storedApiKey;

    /** The selected server stays the same when its active world changes. */
    @Column(name = "foundry_server", columnDefinition = "TEXT")
    public String foundryServer;

    @Column(name = "client_id", length = 128)
    public String clientId;

    @Column(name = "roll_channel_id", length = 20)
    public String rollChannelId;

    @Column(name = "chat_channel_id", length = 20)
    public String chatChannelId;

    @Column(name = "sse_enabled", nullable = false)
    public boolean sseEnabled = false;

    @Column(name = "encounter_channel_id", length = 20)
    public String encounterChannelId;

    @Column(name = "scene_channel_id", length = 20)
    public String sceneChannelId;

    @Column(name = "hp_alert_percent", nullable = false)
    public int hpAlertPercent = 25;

    @Column(name = "encounter_message_id", length = 20)
    public String encounterMessageId;

    /** The bot keeps no encounter id that is longer than this. An id of Foundry has 16 characters. */
    public static final int ENCOUNTER_ID_MAX = 64;

    /** The Foundry id of the encounter that the tracker shows, or null. */
    @Column(name = "encounter_id", length = ENCOUNTER_ID_MAX)
    public String encounterId;

    @Column(name = "whisper_sync", nullable = false)
    public boolean whisperSync = false;

    @Column(name = "scene_message_id", length = 20)
    public String sceneMessageId;

    @Column(name = "actor_channel_id", length = 20)
    public String actorChannelId;

    /**
     * The scopes of the relay key, separated by commas.
     *
     * <p>The bot writes them at pairing and after each {@code GET /key} read. Null means that
     * no read has filled them yet. The menu then shows every capability. The executor refuses
     * every GM and destructive capability until a read fills the list.
     */
    @Column(name = "granted_scopes", columnDefinition = "TEXT")
    public String grantedScopes;

    /** A relay read made before a new pairing cannot select a world for the new key. */
    public boolean samePairing(GuildConfig other) {
        return Objects.equals(relayUrl, other.relayUrl)
            && Objects.equals(storedApiKey, other.storedApiKey);
    }

    /** The relay key in plain text. */
    public String apiKey(KeyCipher cipher) {
        return cipher.decrypt(storedApiKey);
    }

    public void storeApiKey(KeyCipher cipher, String plainKey) {
        storedApiKey = cipher.encrypt(plainKey);
    }

    /** Takes the stored key of {@code other} as it is, with no decrypt. */
    void copyStoredKeyFrom(GuildConfig other) {
        storedApiKey = other.storedApiKey;
    }

    /** The granted scopes as a set. An empty set means that the bot does not know them yet. */
    public java.util.Set<String> grantedScopeSet() {
        if (grantedScopes == null || grantedScopes.isBlank()) return java.util.Set.of();
        java.util.Set<String> out = new java.util.LinkedHashSet<>();
        for (String part : grantedScopes.split(",")) {
            String scope = part.trim();
            if (!scope.isEmpty()) out.add(scope);
        }
        return out;
    }
}
