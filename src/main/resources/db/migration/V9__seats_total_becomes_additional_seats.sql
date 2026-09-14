-- organizations.seats_total used to be the org's total seat count, seeded from
-- the plan catalog's defaultSeats at creation/plan-change time. It's now just
-- the EXTRA seats purchased on top of whatever the plan already includes --
-- the effective total is computed at read time as plan.defaultSeats() +
-- additional_seats (see OrganizationController). Existing orgs never actually
-- purchased extra seats, so resetting to 0 is correct, not destructive: it
-- makes their effective total fall back to the plan default instead of the
-- stale hardcoded value that used to live in this column.
ALTER TABLE organizations RENAME COLUMN seats_total TO additional_seats;
ALTER TABLE organizations ALTER COLUMN additional_seats SET DEFAULT 0;
UPDATE organizations SET additional_seats = 0;
