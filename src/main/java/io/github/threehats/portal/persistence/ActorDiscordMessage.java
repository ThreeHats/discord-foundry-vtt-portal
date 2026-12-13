package io.github.threehats.portal.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

@Entity
@Table(name = "actor_discord_message", uniqueConstraints = {
    @UniqueConstraint(columnNames = {"guild_id", "actor_uuid"})
})
public class ActorDiscordMessage extends PanacheEntity {

    @Column(name = "guild_id", nullable = false, length = 20)
    public String guildId;

    @Column(name = "actor_uuid", nullable = false, length = 255)
    public String actorUuid;

    @Column(name = "message_id", length = 20)
    public String messageId;
}
