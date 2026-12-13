-- The scopes the relay granted when this guild paired.
-- The menu hides a capability whose scope the key does not hold, so the user never
-- reaches an action that can only answer 403.
ALTER TABLE guild_config ADD COLUMN granted_scopes TEXT;
