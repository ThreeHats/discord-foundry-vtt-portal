-- Keep existing guild ids unchanged. A category key holds two Discord ids and a slash.
ALTER TABLE guild_config ALTER COLUMN guild_id TYPE VARCHAR(41);
ALTER TABLE user_mapping ALTER COLUMN guild_id TYPE VARCHAR(41);
ALTER TABLE actor_discord_message ALTER COLUMN guild_id TYPE VARCHAR(41);
