# Folder/Sketch Share-Link Design

Status: **implemented**, with two small deviations from the original design
below (noted where they occur): the token is `SecureRandom` + URL-safe base64
rather than literally base62 (equivalent entropy, no custom alphabet needed),
and org-scoping is a resolved `restricted_to_org_id` FK captured at creation
time rather than a bare `requires_org_membership` boolean. See
`DOCUMENTATION.md` §11 for the full implementation summary and the two
"Decisions locked in" bullets covering this feature and the "Shared files"
sidebar view built alongside it — including a real, pre-existing bug this work
surfaced (non-owners couldn't open shared sketch content at all, independent
of share links). The rest of this document is the original design record,
kept for context; the "Open questions" section's answers are now decided (see
those bullets in `DOCUMENTATION.md`).

## Why this is a separate feature from direct sharing

The existing `folder_shares`/`sketch_shares` tables grant access to a specific
known `userId` or `orgId` — the granter picks a target from a list. A **share
link** ("anyone with the link can view") has no target picked in advance; the
link itself has to carry enough proof to grant access to whoever opens it.

This is also a different security model from the org **join code** (see
`DOCUMENTATION.md` §11's invitation design): a join code is low-entropy
(6 digits) and safe specifically because it only files an approval-gated
*request* — a human still has to say yes. A share link has no approval step;
whoever holds it gets in immediately. That means the link token itself must
carry real entropy — it *is* the credential, not a request trigger. Do not
reuse the join-code generation approach for this.

## Table design

```sql
CREATE TABLE resource_share_links (
    id character varying(36) PRIMARY KEY,
    resource_type character varying(10) NOT NULL,     -- 'FOLDER' or 'SKETCH'
    resource_id character varying(36) NOT NULL,
    token character varying(64) NOT NULL UNIQUE,       -- 256-bit random, base62 -- a real bearer credential
    permission character varying(10) NOT NULL,         -- VIEW or EDIT (SharePermission enum, reused)
    created_by_user_id character varying(36) NOT NULL REFERENCES users(id),
    requires_org_membership boolean NOT NULL DEFAULT false,
    expires_at timestamp(6) without time zone,
    revoked_at timestamp(6) without time zone,
    created_at timestamp(6) without time zone NOT NULL
);
CREATE INDEX idx_share_links_resource ON resource_share_links(resource_type, resource_id) WHERE revoked_at IS NULL;
```

- `token`: generated with `SecureRandom`, 32+ raw bytes, base62-encoded. Not a
  6-digit code — this one grants real access on its own, so it needs a real
  keyspace (versus the join code, which only creates an approval-gated
  request and can afford to be short).
- `requires_org_membership`: when true, the link only works for someone who is
  already an ACTIVE member of the resource's org (a middle ground between
  "fully private" and "anyone on the internet with the link") — matches the
  Google-Drive-style "anyone in this organization with the link" option.
- No `max_uses`/single-use field: unlike the join code, a share link is
  expected to be reusable by design (you paste it into a doc, multiple people
  open it). Expiry (`expires_at`) and manual revocation are the only lifecycle
  controls, which is consistent with how most products treat share links.

## How resolving a link should integrate with the existing access engine

Resolving a link (`GET /sketch/v1/share-links/{token}`) should **not** become
a second, parallel access-check path alongside `AccessControlService`. Instead:

1. Validate the token: exists, not expired, not revoked, and — if
   `requires_org_membership` — caller has an ACTIVE `OrgMembership` for the
   resource's org.
2. On first successful resolution for a given user, create (or reuse, if one
   already exists) a normal `FolderShare`/`SketchShare` row for that specific
   user at the link's `permission`, exactly as if someone had shared it to
   them directly.
3. Set that new share row's `derived_from_share_id` to a synthetic share
   representing the link itself (or a dedicated marker), so the existing
   cascade-revoke logic in `AccessControlService` already knows how to walk
   and revoke every share that came from this link, with zero new revocation
   code.
4. From then on, access checks go through the same
   `AccessControlService.resolveFolderAccess`/`resolveSketchAccess` ceiling +
   inheritance logic everyone else uses — no separate "is this a valid link
   token" check sprinkled through folder/sketch read paths.

This is the main design constraint worth preserving if this gets built later:
**a share link is just an alternate way to originate a normal share row**, not
a new access-control code path. Revoking the link later does not retroactively
pull already-granted access (consistent with how revoke already works today);
if "revoke link = revoke everyone who joined via it" is wanted, that's exactly
what cascade-revoke on the link's synthetic share already gives for free.

## API shape (when this gets built)

```
POST   /sketch/v1/folders/{id}/share-links     → { permission, requiresOrgMembership, expiresAt } → { token, url }
POST   /sketch/v1/{id}/share-links             → same, for sketches
DELETE /sketch/v1/share-links/{linkId}         → revoke
GET    /sketch/v1/share-links/resolve/{token}  → validates + provisions a real share row for the caller, redirects into the resource
```

## Open questions to decide when this is picked up

- Should a revoked/expired link's already-granted shares be automatically
  revoked too, or left standing until someone explicitly revokes them? (Leaning
  toward: left standing, matching today's "revoke is explicit, not implicit"
  convention — but worth confirming against product expectations at the time.)
- Rate limiting link resolution attempts (a token is guessable in theory at
  astronomically low probability, but still worth the same defensive posture
  as everything else exposed to unauthenticated or lightly-authenticated
  traffic).
- Whether `requires_org_membership` needs a stricter variant scoped to a
  specific *role* (e.g. link only usable by ADMIN+) — not needed for a first
  cut, flagging as a possible extension.
