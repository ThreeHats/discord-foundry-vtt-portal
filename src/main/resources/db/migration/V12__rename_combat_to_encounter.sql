-- The encounter tracker keeps its channel and message ids in these columns.
ALTER TABLE guild_config RENAME COLUMN combat_channel_id TO encounter_channel_id;
ALTER TABLE guild_config RENAME COLUMN combat_message_id TO encounter_message_id;
