-- How the Discord user proved the link: CODE (typed in Foundry), GM (made by a Foundry GM
-- in Manage players) or PAIRING (the member who paired the relay, once, with no code).
ALTER TABLE user_mapping ADD COLUMN method VARCHAR(16) NOT NULL DEFAULT 'CODE';
UPDATE user_mapping SET method = 'GM' WHERE linked_by IS NOT NULL;
