-- Moves notification text off the server: `message` was fully-rendered English at
-- creation time (see the old Notification.java docstring); `params` now stores just
-- the interpolation values (a small JSON object), and the client resolves the display
-- text via its i18n bundle using `type` to pick the translation key -- see
-- NotificationBell.jsx's NOTIFICATION_KEY_BY_TYPE. Existing rows are backfilled from
-- their old `message` text (both templates below are fixed, literal-separator strings,
-- not user-authored, so the split is exact) rather than left blank.

ALTER TABLE notifications ADD COLUMN params TEXT;

UPDATE notifications
SET params = json_build_object(
    'requesterName', split_part(message, ' wants to join ', 1),
    'orgName', split_part(message, ' wants to join ', 2)
)::text
WHERE type = 'ORG_JOIN_REQUEST';

UPDATE notifications
SET params = json_build_object(
    'orgName', substring(message from 'Your request to join (.*) was approved')
)::text
WHERE type = 'ORG_JOIN_APPROVED';

UPDATE notifications
SET params = json_build_object(
    'orgName', substring(message from 'Your request to join (.*) was rejected')
)::text
WHERE type = 'ORG_JOIN_REJECTED';

ALTER TABLE notifications ALTER COLUMN params SET NOT NULL;
ALTER TABLE notifications DROP COLUMN message;
