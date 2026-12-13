CREATE TABLE guild_config (
    guild_id       VARCHAR(20)  NOT NULL,
    relay_url      VARCHAR(512) NOT NULL,
    api_key        VARCHAR(256) NOT NULL,
    client_id      VARCHAR(128),
    roll_channel_id VARCHAR(20),
    chat_channel_id VARCHAR(20),
    sse_enabled    BOOLEAN NOT NULL DEFAULT FALSE,
    CONSTRAINT pk_guild_config PRIMARY KEY (guild_id)
);

CREATE TABLE user_mapping (
    id              BIGSERIAL    NOT NULL,
    guild_id        VARCHAR(20)  NOT NULL,
    discord_user_id VARCHAR(20)  NOT NULL,
    foundry_user_id VARCHAR(255) NOT NULL,
    CONSTRAINT pk_user_mapping PRIMARY KEY (id),
    CONSTRAINT uq_user_mapping_guild_discord UNIQUE (guild_id, discord_user_id)
);
