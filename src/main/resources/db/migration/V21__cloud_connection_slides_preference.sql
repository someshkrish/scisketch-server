-- Which connected drive Play should open slides in (at most one row per user is true; enforced in
-- the service). Lives on the connection so it disappears with it when the account is disconnected.
ALTER TABLE cloud_storage_connections ADD COLUMN preferred_for_slides boolean NOT NULL DEFAULT false;
