UPDATE guild_config SET hp_alert_percent = 25 WHERE hp_alert_percent IS NULL;
UPDATE guild_config SET whisper_sync = false WHERE whisper_sync IS NULL;
ALTER TABLE guild_config ALTER COLUMN hp_alert_percent SET NOT NULL;
ALTER TABLE guild_config ALTER COLUMN whisper_sync SET NOT NULL;
