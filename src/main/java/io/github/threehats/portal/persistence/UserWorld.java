package io.github.threehats.portal.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** A Discord member's explicit choice within one guild or configured category. */
@Entity
@Table(name = "user_world")
public class UserWorld {
    @Embeddable
    public record Key(@Column(name = "guild_id", length = 41) String guildId,
                      @Column(name = "discord_user_id", length = 20) String discordUserId) {}

    @EmbeddedId
    Key id;

    @Column(name = "client_id", nullable = false, length = 128)
    String clientId;

    @Column(name = "foundry_server", columnDefinition = "TEXT")
    String foundryServer;

    @Column(name = "interaction_id", nullable = false)
    long interactionId;
}
