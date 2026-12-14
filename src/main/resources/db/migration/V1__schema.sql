-- One row for each Discord server: its relay, its world and its channels.
CREATE TABLE guild_config (
    guild_id             VARCHAR(20)  NOT NULL,
    relay_url            VARCHAR(512) NOT NULL,
    api_key              VARCHAR(256) NOT NULL,
    client_id            VARCHAR(128),
    roll_channel_id      VARCHAR(20),
    chat_channel_id      VARCHAR(20),
    sse_enabled          BOOLEAN      NOT NULL DEFAULT FALSE,
    encounter_channel_id VARCHAR(20),
    scene_channel_id     VARCHAR(20),
    hp_alert_percent     INT          NOT NULL DEFAULT 25,
    encounter_message_id VARCHAR(20),
    whisper_sync         BOOLEAN      NOT NULL DEFAULT FALSE,
    scene_message_id     VARCHAR(20),
    actor_channel_id     VARCHAR(20),
    -- The scopes that the relay granted when the server paired.
    granted_scopes       TEXT,
    -- The Foundry id of the encounter that the tracker message shows.
    encounter_id         VARCHAR(64),
    CONSTRAINT pk_guild_config PRIMARY KEY (guild_id)
);

-- A link is (guild, world, Discord user) to a Foundry user _id that the user proved.
-- A row with no verified_at reads as unlinked.
CREATE TABLE user_mapping (
    id                BIGSERIAL    NOT NULL,
    guild_id          VARCHAR(20)  NOT NULL,
    discord_user_id   VARCHAR(20)  NOT NULL,
    foundry_user_name VARCHAR(255),
    active_actor_uuid VARCHAR(255),
    foundry_user_id   VARCHAR(32),
    client_id         VARCHAR(128),
    foundry_role      SMALLINT,
    verified_at       TIMESTAMP,
    -- The Discord id of the GM who made the link. NULL for a code link.
    linked_by         VARCHAR(20),
    -- How the Discord user proved the link: CODE (typed in Foundry), GM (made by a Foundry GM
    -- in Manage players) or PAIRING (the member who paired the relay, once, with no code).
    method            VARCHAR(16)  NOT NULL DEFAULT 'CODE',
    CONSTRAINT pk_user_mapping PRIMARY KEY (id),
    CONSTRAINT uq_user_mapping_guild_client_discord UNIQUE (guild_id, client_id, discord_user_id),
    CONSTRAINT uq_user_mapping_guild_client_foundry UNIQUE (guild_id, client_id, foundry_user_id)
);

CREATE TABLE actor_discord_message (
    id         BIGSERIAL    NOT NULL,
    guild_id   VARCHAR(20)  NOT NULL,
    actor_uuid VARCHAR(255) NOT NULL,
    message_id VARCHAR(20),
    CONSTRAINT pk_actor_discord_message PRIMARY KEY (id),
    CONSTRAINT uq_actor_discord_message UNIQUE (guild_id, actor_uuid)
);

-- Hibernate takes the ids from these sequences, in blocks of 50.
CREATE SEQUENCE user_mapping_SEQ START WITH 1 INCREMENT BY 50;
CREATE SEQUENCE actor_discord_message_SEQ START WITH 1 INCREMENT BY 50;
