-- A personal choice can precede the verified link to that world.
CREATE TABLE user_world (
    guild_id        VARCHAR(41)  NOT NULL REFERENCES guild_config(guild_id) ON DELETE CASCADE,
    discord_user_id VARCHAR(20)  NOT NULL,
    client_id       VARCHAR(128) NOT NULL,
    foundry_server  TEXT,
    interaction_id  BIGINT NOT NULL,
    PRIMARY KEY (guild_id, discord_user_id)
);
