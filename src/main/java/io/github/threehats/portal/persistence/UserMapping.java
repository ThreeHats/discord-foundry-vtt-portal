package io.github.threehats.portal.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.LocalDateTime;

@Entity
@Table(name = "user_mapping", uniqueConstraints = {
    @UniqueConstraint(columnNames = {"guild_id", "client_id", "discord_user_id"}),
    @UniqueConstraint(columnNames = {"guild_id", "client_id", "foundry_user_id"})
})
public class UserMapping extends PanacheEntity {

    @Column(name = "guild_id", nullable = false, length = 20)
    public String guildId;

    @Column(name = "client_id", length = 128)
    public String clientId;

    @Column(name = "discord_user_id", nullable = false, length = 20)
    public String discordUserId;

    /** The Foundry user {@code _id}. Null on a row from before verified links. */
    @Column(name = "foundry_user_id", length = 32)
    public String foundryUserId;

    /** The Foundry user name, for display only. */
    @Column(name = "foundry_user_name", length = 255)
    public String foundryUserName;

    /** The Foundry role of the user at the last read that the bot stored. */
    @Column(name = "foundry_role")
    public Short foundryRole;

    /** Null means that nobody proved the link, thus the row reads as unlinked. */
    @Column(name = "verified_at")
    public LocalDateTime verifiedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "method", nullable = false, length = 16)
    public LinkMethod method = LinkMethod.CODE;

    /** The Discord id of the GM who made a {@link LinkMethod#GM} link. Null for the other methods. */
    @Column(name = "linked_by", length = 20)
    public String linkedBy;

    @Column(name = "active_actor_uuid", length = 255)
    public String activeActorUuid;
}
