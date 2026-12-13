-- Hibernate's pooled sequence allocator for actor_discord_message.id.
-- BIGSERIAL in V5 created actor_discord_message_id_seq internally, but
-- Hibernate looks for actor_discord_message_SEQ (increment 50).
CREATE SEQUENCE IF NOT EXISTS actor_discord_message_SEQ START WITH 1 INCREMENT BY 50;
