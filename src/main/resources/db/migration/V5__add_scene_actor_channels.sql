ALTER TABLE guild_config ADD COLUMN scene_message_id VARCHAR(20);
ALTER TABLE guild_config ADD COLUMN actor_channel_id VARCHAR(20);

CREATE TABLE IF NOT EXISTS actor_discord_message (
    id             BIGSERIAL    NOT NULL,
    guild_id       VARCHAR(20)  NOT NULL,
    actor_uuid     VARCHAR(255) NOT NULL,
    message_id     VARCHAR(20),
    CONSTRAINT pk_actor_discord_message PRIMARY KEY (id),
    CONSTRAINT uq_actor_discord_message UNIQUE (guild_id, actor_uuid)
);
