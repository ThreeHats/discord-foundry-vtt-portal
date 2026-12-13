-- The Foundry id of the encounter that the tracker message shows. With it, a stream that
-- opens again can tell that the channel has the message of the running encounter already.
ALTER TABLE guild_config ADD COLUMN encounter_id VARCHAR(64);
