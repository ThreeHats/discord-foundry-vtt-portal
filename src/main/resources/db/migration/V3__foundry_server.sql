-- A server can run a different world after a restart. Keep its name separately.
ALTER TABLE guild_config ADD COLUMN foundry_server TEXT;
