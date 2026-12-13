ALTER TABLE guild_config ADD COLUMN combat_channel_id VARCHAR(20);
ALTER TABLE guild_config ADD COLUMN scene_channel_id VARCHAR(20);
ALTER TABLE guild_config ADD COLUMN hp_alert_percent INT DEFAULT 25;
ALTER TABLE guild_config ADD COLUMN combat_message_id VARCHAR(20);
ALTER TABLE guild_config ADD COLUMN whisper_sync BOOLEAN DEFAULT false;
