-- M8: GitHub integration.

-- GitHub can suspend an installation (the owner pauses the App). While suspended, TestPilot
-- ignores its events and Action requests get the safe answer (run the full suite).
ALTER TABLE installations ADD COLUMN suspended_at TIMESTAMPTZ;

-- The webhook's handling result, for debugging deliveries without storing their payloads.
ALTER TABLE webhook_deliveries ADD COLUMN detail VARCHAR(255);
