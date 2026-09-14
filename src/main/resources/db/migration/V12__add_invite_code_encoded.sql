-- Base64 copy of the invite code so an OWNER/ADMIN can re-view a live code
-- after navigating away, not just at the instant it's generated -- see
-- InvitationService's class docstring for why base64 (not encryption) is an
-- accepted, disclosed tradeoff here.
ALTER TABLE org_invite_codes ADD COLUMN code_encoded character varying(16) NOT NULL DEFAULT '';
