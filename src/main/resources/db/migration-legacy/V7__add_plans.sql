-- Phase 4a — licensing entitlement reference data.
--
-- The seed values are deliberately NOT a commercial decision: FREE's
-- 150 DPI is the code's existing default (ExportService) and PRO's 600 is
-- its existing ceiling (node-microservice exportSchema.js's Zod cap), so
-- these two rows are today's single behaviour split in two. The team
-- replaces them with real numbers by editing rows — which is the whole
-- reason limits live in the DB rather than in code.
--
-- `features` is a comma-separated capability-key list rather than a
-- boolean column per feature, so gating something new later is a row edit
-- rather than a migration + entity + DTO change. Empty = no extra
-- capabilities beyond the numeric limits.

CREATE TABLE plans (
    code character varying(30) PRIMARY KEY,
    name character varying(100) NOT NULL,
    max_export_dpi integer NOT NULL,
    watermark_exports boolean NOT NULL,
    features character varying(1000) NOT NULL DEFAULT '',
    sort_order integer NOT NULL
);

INSERT INTO plans (code, name, max_export_dpi, watermark_exports, features, sort_order) VALUES
('FREE', 'Free', 150, true,  '',            1),
('PRO',  'Pro',  600, false, 'export-pptx', 2);

-- Nullable and with NO database default, deliberately: an account that has
-- never been explicitly assigned a plan resolves through
-- `entitlements.default-plan` in EntitlementService instead. That is what
-- lets a whole install be flipped between "gated" and
-- "unrestricted-until-billing-exists" by one property rather than a
-- migration — see the open question recorded for Salt.
ALTER TABLE users ADD COLUMN plan_code character varying(30) REFERENCES plans(code);
