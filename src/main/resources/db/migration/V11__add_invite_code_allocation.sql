-- Caps an invite code's redemptions at a fixed allocation, which reserves
-- that many seats against the org's total the moment the code is generated
-- (not just once someone redeems it) -- see DOCUMENTATION.md §11 and
-- InvitationService.generateCode/reservedSeats.
ALTER TABLE org_invite_codes ADD COLUMN allocation integer NOT NULL DEFAULT 1;
