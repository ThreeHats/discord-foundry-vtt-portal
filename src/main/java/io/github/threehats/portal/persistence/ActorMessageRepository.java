package io.github.threehats.portal.persistence;

import io.quarkus.hibernate.orm.panache.PanacheRepository;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.transaction.Transactional;

import java.util.Optional;

@ApplicationScoped
public class ActorMessageRepository implements PanacheRepository<ActorDiscordMessage> {

    public Optional<ActorDiscordMessage> findByGuildAndActor(String guildId, String actorUuid) {
        return find("guildId = ?1 and actorUuid = ?2", guildId, actorUuid).firstResultOptional();
    }

    @Transactional
    public void upsertMessageId(String guildId, String actorUuid, String messageId) {
        Optional<ActorDiscordMessage> existing = findByGuildAndActor(guildId, actorUuid);
        if (existing.isPresent()) {
            existing.get().messageId = messageId;
        } else {
            ActorDiscordMessage msg = new ActorDiscordMessage();
            msg.guildId = guildId;
            msg.actorUuid = actorUuid;
            msg.messageId = messageId;
            persist(msg);
        }
    }

}
