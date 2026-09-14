# File/Folder Sharing — UI & Policy Design

Status: **implemented** (named sharing: person via org-member picker, person
via external email, whole org). `AccessControlService` now enforces
`allowExternalSharing` and restricts org-targeted shares to orgs the granter
actually belongs to; `ShareController` gained `GET .../shares` (list) and
email-to-userId resolution; the client got `ShareModal` (in
`src/features/sharing/`), wired into `SketchGrid.jsx`'s card menu/hover icon
and `SideNavBar.jsx`'s folder menu. 189 backend tests passing, verified live
end-to-end (policy block, org-member search, org-wide share, revoke).

**Update**: the "General access" / public link tier (Restricted /
Anyone-at-org / Anyone-with-the-link) described below as not-yet-built is now
implemented -- see `SHARING_LINKS_DESIGN.md` (status updated there) and
`DOCUMENTATION.md` §11. `ShareModal` now has both sections: "People with
access" (this doc) and "General access" (the link tier).

Still simplified from the mockup, by deliberate KISS choice rather than
oversight:
- **Revoke confirmation** uses a plain `window.confirm()` (same pattern
  `InviteModal.jsx`'s revoke already uses), not a custom popover with an
  exact cascade-impact count — showing a precise "this affects N people"
  count would need a new preview endpoint; the generic warning text doesn't.
- **Add-person UI** is two separate controls (`OrgMemberPicker` for in-org,
  a plain email field + button for external) rather than one magic input
  that guesses which mode you mean — simpler to implement correctly, and
  arguably clearer for the user than an input that changes behavior based on
  what it thinks you typed.
- **Raising a permission** (VIEW → EDIT) issues a fresh `POST` grant rather
  than mutating the existing share row in place — the backend has no
  "upsert" grant, only append-only grants + downgrade-only `PATCH`; since
  "highest grant wins" already resolves correctly across multiple rows for
  the same person, this needed no backend change, just client-side branching
  on which direction the permission is moving (see `ShareModal.jsx`'s
  `handleChangePermission`).

The rest of this doc is the original design record, kept for context.

## Where the Share action goes (grounded in the real components)

- `SketchGrid.jsx`'s per-card three-dot menu (`Open, Rename, Move to folder...,
  Duplicate, [divider], Delete`) gains **Share** as the *second* item, right
  after Open — matching Drive/Notion putting it near the top of the menu, not
  buried with maintenance actions.
- A visible Share icon also appears directly in the card footer on hover
  (next to the three-dot button), since burying the single most common
  secondary action three clicks deep is worse UX than the current menu-only
  pattern.
- Folders only exist in the sidebar today (no folder cards in the grid, no
  nested-folder UI client-side despite the backend having
  `folders.parent_folder_id`) — `SideNavBar.jsx`'s folder three-dot menu
  (currently just Rename/Delete) gains Share too.
- The "Shared files" sidebar nav item already exists and already routes
  somewhere, but `SketchGrid.jsx`'s `activeView === 'shared'` branch is a pure
  static stub (hardcoded empty state, no fetch at all). Making sharing real
  means this needs a real backing endpoint eventually (something like
  `GET /sketch/v1/shared-with-me`) — flagged here since it's a natural
  companion to this feature, not separate scope creep, but not designed in
  detail yet.

Mockup: https://claude.ai/code/artifact/130ab5fe-e8e1-443f-89b3-546acaf362b0
(four artboards: card entry points, the main dialog, the external-sharing-blocked
state, and general-access-expanded + revoke-confirm).

## The two-axis share model (industry standard — Drive/Notion/Figma all converge here)

| | People with access | General access |
|---|---|---|
| What | Named people/orgs, each with their own permission | One shared link, one permission, on/off |
| Backed by | `FolderShare`/`SketchShare` (already built) | `resource_share_links` (see `SHARING_LINKS_DESIGN.md` — designed, not built) |
| Entropy model | Ceiling-checked grant to a known identity | Real bearer token — the link *is* the credential |

One dialog, two sections — not three separate flows.

## Adding a person: two different inputs for two different trust boundaries

- **In-org**: a searchable dropdown, *not* a full member list fetched up
  front — see the new paginated search endpoint below. This is the common
  case (people share with teammates far more than strangers) and needs zero
  fuzzy-search infrastructure since it's scoped to one org's membership.
- **External** (anyone not an active member of the sharer's *active* org —
  there's no `org_id` on sketches/folders yet, so policy is evaluated against
  the sharer's active org, same principle `EntitlementService`/
  `AccessControlService` already use everywhere else): exact-email entry
  only, deliberately — not a search box. Matches Drive/Notion/Figma's own
  choice here, and for good reason: fuzzy/prefix search over "anyone who has
  ever had an account" is an account-enumeration vector (letting anyone probe
  which emails are registered) that a bounded, already-fetched in-org list
  doesn't have.
- **Adding the whole org**: a single row in the same picker — "Everyone at
  {org}" — using the existing `shared_with_org_id` path. No schema change.

### Org-member search endpoint (corrected for scale — the point of this doc's latest revision)

Reusing the existing `GET /organizations/v1/{orgId}/members` was the first
instinct and is wrong on two counts: it's paginated already, but it's gated
by `requireManagerMembership` (OWNER/ADMIN only) — sharing is a *plain member*
action, so a MEMBER must be able to look up teammates even though they can't
see the org's management page at all. It also returns more than a share
picker needs (role, etc.). So this is a new, narrower, member-level endpoint:

```
GET /organizations/v1/{orgId}/members/search?q=<optional>&page=0&size=10
```

- **Auth**: any ACTIVE member of `orgId`, any role — a new
  `OrganizationService.requireActiveMembership(userId, orgId)` (just checks
  ACTIVE status, no role check), sitting alongside the existing
  `requireManagerMembership` rather than replacing or complicating it.
- **`q`** (optional): case-insensitive substring match against display name
  or email. Blank `q` returns members alphabetically by display name, so
  pagination stays stable while scrolling without a search term.
- Excludes the caller's own user id.
- Response: `Page<{ id, name, email }>` — deliberately minimal, no role, no
  join date; a share picker doesn't need org-management data.
- No new infrastructure: the query is scoped to one org's membership (already
  small, already indexed via the `org_memberships.org_id` FK), so a plain
  `LOWER(u.displayName) LIKE ... OR LOWER(u.email) LIKE ...` is fast at any
  realistic org size. `pg_trgm` is the next lever if that ever stops being
  true — still no Elasticsearch.
- Client pairing: debounce the input (~250-300ms), re-query from `page=0` on
  each new search term, infinite-scroll (`page++` on scroll-to-bottom) when
  no search term has narrowed the list yet.

## Enforcing `allowExternalSharing` (closes a gap DOCUMENTATION.md §11 already flagged as deferred)

`AccessControlService.grantFolderAccess`/`grantSketchAccess` don't currently
check the org's sharing policy at all. Adding the check:

- Resolve the sharer's *active* org (same `CurrentOrgResolver` used
  everywhere else — resources have no `org_id` of their own).
- If the grant target is a user who is **not** an ACTIVE member of that org,
  and `allowExternalSharing` is false for that org, reject with a specific
  error — not a generic 403: *"External sharing is off for {orgName} — ask
  an admin to enable it, or share with someone in your organization
  instead."* The client shows this inline, under the add-person input, the
  moment a non-member email is entered — the rest of the dialog (existing
  shares, general access) stays usable; this only blocks the one attempted
  action.
- The same flag gates which General Access tiers are offered: "Anyone with
  the link" (fully public) only appears when `allowExternalSharing` is true;
  otherwise the link tier options are Restricted / "Anyone at {org}" only.

## Revoke flow

- **Removing a named person**: instant for a direct share. If it's a folder
  share with derived sub-shares (someone re-shared a subfolder from it), show
  a confirm first — *"This will also remove access for N people who got
  access through this folder"* — using the cascade machinery
  `AccessControlService.revokeFolderShare` already has. Don't cascade
  silently.
- **Link sharing**: "Reset link" (revokes the old token, issues a new URL —
  old link stops working immediately) vs. turning General Access back to
  Off (stops *new* people from joining via the link; people who already
  redeemed it keep their access, per the tradeoff already documented in
  `SHARING_LINKS_DESIGN.md`). State this plainly in the UI — it's the one
  part of link-sharing that surprises people if left implicit.

## Open items not yet decided

- ~~The real backing endpoint for "Shared files"~~ — built:
  `GET /sketch/v1/shared-with-me`, see `DOCUMENTATION.md` §11.
- Whether the add-person picker should also exclude people who already have
  a direct share on this specific resource (leaning: yes, client-side filter
  against the dialog's own already-loaded "People with access" list, no
  server change needed) — not fully settled.
- Whether sharing with a person who has no SciSketch account at all should be
  supported (Google-Docs-style "they get access once they sign up"). Current
  schema only supports `shared_with_user_id` (existing account) or
  `shared_with_org_id` — no pending-email share type. Leaning toward requiring
  an existing account for v1 (simpler, no schema change) and flagging this as
  a future enhancement rather than building it now.
