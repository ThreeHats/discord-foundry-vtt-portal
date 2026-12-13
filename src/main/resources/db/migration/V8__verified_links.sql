-- A link is (guild, world, Discord user) to a Foundry user _id that the user proved.
-- The old column held a free-text name. It stays for display only, and its rows have
-- no verified_at, thus they read as unlinked.
ALTER TABLE user_mapping RENAME COLUMN foundry_user_id TO foundry_user_name;
ALTER TABLE user_mapping ALTER COLUMN foundry_user_name DROP NOT NULL;

ALTER TABLE user_mapping ADD COLUMN foundry_user_id VARCHAR(32);
ALTER TABLE user_mapping ADD COLUMN client_id VARCHAR(128);
ALTER TABLE user_mapping ADD COLUMN foundry_role SMALLINT;
ALTER TABLE user_mapping ADD COLUMN verified_at TIMESTAMP;
-- The Discord id of the GM who made the link. NULL for a code link.
ALTER TABLE user_mapping ADD COLUMN linked_by VARCHAR(20);

ALTER TABLE user_mapping DROP CONSTRAINT uq_user_mapping_guild_discord;
ALTER TABLE user_mapping ADD CONSTRAINT uq_user_mapping_guild_client_discord
    UNIQUE (guild_id, client_id, discord_user_id);
ALTER TABLE user_mapping ADD CONSTRAINT uq_user_mapping_guild_client_foundry
    UNIQUE (guild_id, client_id, foundry_user_id);
