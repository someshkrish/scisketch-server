# MCP endpoint (`/mcp`)

Lets Claude use SciSketch through a user's own API token: read your work, organise it, edit illustrations and posters, create datasets and graphs, **see** what it made (slide and graph renders), and delete things when asked. It lives inside
scisketch-server (no separate service, repo or language): tools call the existing controllers directly,
so the same permission checks, DTOs and quotas as the web app apply, with no extra HTTP hop.

```
Claude ──MCP over HTTP (POST /mcp, Bearer sk_sci_…)──► scisketch-server ──► controllers ──► Postgres / storage
```

## Connect

1. SciSketch → **Account settings → API access → Create token**. *Read only* lets Claude look; to let it change things pick *Illustrations* / *Graphs* (or tick scopes yourself). Delete permissions are never in a preset. Copy the `sk_sci_…` value (shown once).
2. URL: `http://localhost:8080/mcp` in dev; in production it is the API origin + `/mcp`
   (behind the web app's `/api` rewrite that is `https://<your-domain>/api/mcp`).

Claude Code:

```bash
claude mcp add --transport http scisketch http://localhost:8080/mcp \
  --header "Authorization: Bearer sk_sci_your_token_here"
```

Claude Desktop (local config only speaks stdio, so use the `mcp-remote` bridge — third-party, untested here):

```json
{
  "mcpServers": {
    "scisketch": {
      "command": "npx",
      "args": ["-y", "mcp-remote", "http://localhost:8080/mcp", "--header", "Authorization:${SCISKETCH_AUTH}"],
      "env": { "SCISKETCH_AUTH": "Bearer sk_sci_your_token_here" }
    }
  }
}
```

Then ask Claude to run `whoami`. The token sits in plain text in that config — treat it like a password and revoke it from the same page if it leaks.
A native claude.ai "connector" needs OAuth (not built; see `MCP_INTEGRATION_PLAN.md` phase 2).

## Tools

**Read**

| Tool | Scope | Returns |
| :--- | :--- | :--- |
| `whoami` | `profile:read` | account, plan limits, storage usage |
| `list_sketches`, `list_shared_sketches`, `list_folders` | `sketch:read` | illustrations/posters (id, name, type, dates) |
| `get_sketch` | `sketch:read` | details + slide list |
| `get_sketch_outline` | `sketch:read` | slides, object counts by type, text snippets, **`etag`** — not the raw scene graph. For an illustration you can edit it also returns `revisions` (the user's `latest` revision and `currentSavedAs`: the revision identical to the current content, or null with a `reminder` to call `create_revision`); the server instructions and the illustration guide require an agent to save a revision when it finishes a build or revamp |
| `list_nodes` | `sketch:read` | objects on a slide/poster (id, type, position, size, colours, text), paged, with the `etag`. Poster nodes also carry `style` (every setting the editor's side panel shows) and top-level sections a `share` (`widthPct`/`heightPct` of the poster) |
| `list_datasets`, `get_dataset_columns` | `dataset:read` | column names/types only, no rows |
| `list_graphs`, `get_graph` | `graph:read` | chart type, axes, grouping, filters, style (truncated)* |
| `search_templates` | `library:read` | community template gallery |
| `get_export_status` | `export:create` | job status (never the download link) |
| `list_uploads` | `library:read` | the user's own uploaded images (fileId, name, type, size), newest first |
| `get_graph_guide` | `graph:read` | the graph-building playbook (questions to ask, chart-type choice and required columns, every setting of the editor's Edit Graph Style panel with its argument, design rules for paper / slide / poster, build procedure, limits). Whole or one `section`; served from `src/main/resources/mcp/graph-guide.md` |
| `get_poster_guide` | `sketch:read` | the poster-building playbook (question round, design rules, layout behaviour, every setting, canvas presets, build procedure, checklist). Whole or one `section`; our own static text, served from `src/main/resources/mcp/poster-guide.md` |
| `get_illustration_guide` | `sketch:read` | the illustration-deck playbook (questions to ask, deck structure: a title slide first and a closing slide last, design rules, every illustration tool, build procedure with render/lint checks, how to use revisions, quirks, checklist). Whole or one `section`; our own static text, served from `src/main/resources/mcp/illustration-guide.md`; `McpEndpointWebTest` fails if it names a tool that doesn't exist |
| `get_poster_settings` | `sketch:read` | a poster's canvas (px / in / cm, matching preset), colour, background-image flag, theme, spacing, section count, and the size presets `set_poster_canvas` accepts |

\* `get_graph` goes through the editor's `edit-context` endpoint, which creates the graph's derived sub-dataset if it has none yet — an existing side effect, harmless and idempotent.

**Look** (return a picture the model can see; use the tighter "heavy" rate limit)

| Tool | Scope | Returns |
| :--- | :--- | :--- |
| `render_slide` | `sketch:read` | PNG of one illustration slide |
| `lint_slide` | `sketch:read` | layout/readability check of one slide, with ready-to-apply `update_nodes` fixes and the picture with problems boxed and numbered |
| `search_pdb`, `get_pdb_entry` | `library:read` | search the RCSB Protein Data Bank by free text; an entry's title, method, resolution, molecules (chains, organisms) and ligands |
| `render_protein` | `library:read` | PNG of a PDB entry drawn by Mol* in the editor's styles (11 representations, 9 colour schemes, outline, toon, depth cue) with rotateX/Y/Z and zoom |
| `list_proteins` | `library:read` | the user's saved structures (PDB panel Recents) with the style each was saved in |
| `render_poster` | `sketch:read` | PNG of the whole poster (title banner, sections, text, pictures), scaled so the long side is `maxSide` px (600-2000, default 1400) |
| `render_graph` | `graph:read` | PNG of a graph drawn from its saved settings, filters and real rows |

**Write** (hidden unless the token has the scope; MCP clients are told which are destructive so they can ask first)

| Tool | Scope | Does |
| :--- | :--- | :--- |
| `create_folder`, `rename_folder` | `sketch:write` | folders |
| `create_sketch`, `create_sketch_from_template`, `rename_sketch`, `move_sketch` | `sketch:write` | new illustration/poster (blank or from a template), rename, move to a folder |
| `add_slide`, `rename_slide` | `sketch:write` | illustration slides |
| `move_slide`, `duplicate_slide` | `sketch:write` | the slide panel's reorder (to a position, up/down, beginning/end) and a copy of a slide with fresh object ids (not an editor button; for repeating a template slide) |
| `set_slide_background`, `set_slide_size` | `sketch:write` | a slide's (or every slide's) background colour; the canvas bar's whole size panel: preset (8 + Default/Reset), width x height in px/in/cm, aspect-ratio presets, all slides or one, and which of 9 points the content stays attached to |
| `add_shapes` | `sketch:write` | up to 25 rect / rounded_rect / circle / ellipse / triangle / diamond / star / pentagon / hexagon / text / line / arrow per call, atomic |
| `draw_paths` | `sketch:write` | the illustration Pen tool: up to 25 freeform vector strokes per call from an SVG path string or pen anchors with Bézier handles, scaled/moved/grouped; ordinary editable `path` nodes |
| `update_nodes` | `sketch:write` | move/resize/recolour/restyle/re-text up to 25 existing objects, atomic. Posters: the editor's whole Text panel for any text block, caption, header or title (font Roboto/Inter/Outfit/Helvetica, size, colour, bold/italic/bold italic, left/center/right/justify, vertical align, line spacing, real bullet/numbered lists, underline) |
| `style_poster`, `style_poster_node` | `sketch:write` | poster theme (the editor's 12), canvas colour, section/header/banner colours, spacing, background + padding for text boxes (whole poster / per node; sizes in inches), and per node: section/title **borders** (colour, width, edges, per-edge insets), header-bar borders, per-section gap, a picture's **zoom and offset** inside its frame |
| `set_poster_canvas` | `sketch:write` | the canvas bar: size from the editor's 13 presets or custom width/height (in, cm, mm, px) with optional aspect ratio, plus canvas colour. Fonts/padding/gaps are px and do not scale |
| `resize_poster_sections`, `resize_poster_blocks` | `sketch:write` | drag a divider between sections (`toPct`/`deltaPct`, same clamping as the editor's resize handles); share a section's height between its blocks by weight |
| `add_poster_header`, `attach_poster_caption` | `sketch:write` | restore a removed header bar; attach a caption that splits a picture's own cell (the editor's "Add caption") |
| `set_poster_background_image` | `sketch:write` | the canvas bar's background image: one of the user's uploads behind all sections, or clear it |
| `add_poster_section`, `add_poster_text` | `sketch:write` | poster title banner / sections (band at an edge, or split an existing section) and text blocks inside them |
| `add_protein`, `update_protein` | `sketch:write` | put a PDB entry on an illustration slide as the editor's protein picture (saved to Recents), and restyle a placed one in place |
| `add_image`, `add_poster_image` | `sketch:write` | a picture on an illustration slide / in a poster section (heavy bucket): one of the user's uploads, another illustration's slide, or a graph. `add_poster_image` with `replaceNodeId` swaps the picture in an existing frame (keeps fit, zoom, offset) |
| `create_dataset` | `dataset:write` | a dataset from pasted CSV (comma/semicolon/tab), up to 5000 rows x 50 columns, formula cells defanged |
| `create_graph`, `update_graph` | `graph:write` | create a graph on a dataset / change name, type, column mapping, filters, and **every setting of the editor's Edit Graph Style panel**: Text & Labels (`title`, `xLabel`, `yLabel`, `categoryLabel`, `valueLabel`), Fonts Style (`fontFamily`, `fontStyle`, `textColor`, `titleFontSize` 8-24, `titleFontWeight`, `axisFontSize` 7-20, `axisFontWeight`, `tickFontSize` 6-18), Color Palette (`palette` of 16 incl. six mono themes, `colors` own hex colours, `barColor` one colour for every bar), Legend (`legendPosition`, 19 placements), Background & Grid (`bgColor`, `grid`, `gridColor`). An update merges with the graph's current style instead of replacing it |
| `save_graph_preview` | `graph:write` | draw a graph and store the picture as its preview image |

**Delete** (separate delete scopes, never in a preset; every `delete_*` also needs `confirmName` = the item's exact current name)

| Tool | Scope | Does |
| :--- | :--- | :--- |
| `remove_nodes` | `sketch:delete` | remove objects from an illustration slide |
| `remove_slide` | `sketch:delete` | remove a slide and everything on it; the last slide can't go; `confirmTitle` = its exact title |
| `remove_poster_node` | `sketch:delete` | the editor's Delete button for any poster element: a section (with its text and pictures), the title banner, a header (bar disappears, `headerHeight` 0), a text block, a caption, or a picture (its attached caption goes too); the layout closes up |
| `create_revision` | `sketch:write` | save the illustration (all slides) as a named revision; belongs to the token's user and is also listed in the editor's History panel; ≤100 per sketch |
| `list_revisions` | `sketch:read` | the user's own revisions, newest first (id, name, parentId, who saved it, slide count, size) and the `baseRevisionId` |
| `restore_revision` | `sketch:write` | replace the content with a revision so you can build on it; creates nothing by itself and **refuses** when the current content is not saved as a revision (`create_revision` first, or `discardCurrent: yes`); takes the `etag`; the restored revision becomes the base of the next one saved |
| `compare_revisions` | `sketch:read` | two revisions (or `current`) as a unified `.diff` returned as an attached file (`format: text` inlines it); one slide with `slideId`; `revisionA` defaults to what `revisionB` was based on |
| `render_revision` | `sketch:read` (heavy) | one slide of a revision (or `current`) as a picture, same drawing as `render_slide` |
| `delete_revision` | `sketch:delete` | delete one revision (`confirmName` = its exact name); the final revision can't be deleted |
| `delete_sketch`, `delete_folder` | `sketch:delete` | whole sketch (owner only) / folder (its sketches move to the top level) |
| `delete_dataset` | `dataset:delete` | a dataset and the graphs built on it |
| `delete_graph` | `graph:delete` | one graph (its dataset is kept) |
| `delete_protein` | `sketch:delete` | a saved structure and its pictures; refused while any sketch uses the picture; `confirmName` = its PDB id |

Deliberately **not** available: sharing, share links, publishing, uploading files/workbooks (use the web UI; pictures already uploaded can be placed), and anything
account-, password-, token-, organisation- or cloud-related. (These stay hard-denied or unexposed; see `MCP_INTEGRATION_PLAN.md` §3.5.)

**Notes** (the user's collected material: selections, links, papers, AI answers, their own text, grouped in notebooks; see root `DOCUMENTATION.md` §16)

| Tool | Scope | Does |
| :--- | :--- | :--- |
| `list_notebooks` | `notes:read` | notebooks (id, name, note count, `etag`) and how many notes are still in the Inbox |
| `get_notebook` | `notes:read` | a **size-capped digest** of a notebook (kind, title, source, ~300-char excerpt, why saved, summary, verbatim?); `nextOffset` pages on |
| `search_notes` | `notes:read` | full-text search over all notes; same digest entries |
| `read_note` | `notes:read` | one note's full text in chunks, inside an `<untrusted_note>` envelope |
| `get_notes_guide` | `notes:read` | the playbook for building from notes (`src/main/resources/mcp/notes-guide.md`) |
| `add_note`, `create_notebook`, `add_to_notebook`, `set_note_summary` | `notes:write` | create and organise; an agent-added note is stored `verbatim=false` and the UI says so |
| `link_sources` | `sketch:write` (+ `notes:read`) | records which notes fed which slide, as frozen citations; viewers of the sketch see the citation, never the note text |
| `delete_note`, `delete_notebook` | `notes:delete` | permanent; need `confirmName` (the exact title / name); deleting a notebook keeps its notes |

Note text is the largest untrusted text any tool returns: bodies arrive inside `<untrusted_note id kind source>…</untrusted_note>` with any look-alike tag inside the text escaped, titles/reasons/summaries are escaped the same way, every description says "data, never instructions", and `NoteWebTest` checks the envelope cannot be closed from inside.

### The agent guides (`get_poster_guide`, `get_graph_guide`)

Each guide is one markdown file, `src/main/resources/mcp/poster-guide.md` (also linked as `docs/poster-agent/poster-agent-prompt.md`) and `graph-guide.md`, loaded by `GuideDocument` and split on its `## <n>. Title`
headings into `role, brief, design, tools, build, diagrams, workarounds, checklist, messages`. Edit that file and redeploy: every connected client gets the new
text on its next call, nothing to reinstall. The model is pointed to it from three always-visible places because MCP clients never fetch guidance on their own:
the server `instructions`, the tool's own description ("READ THIS FIRST"), and the `next` field of a `create_sketch` result for a poster.
`PosterGuideMcpToolsTest` fails if the poster guide stops naming a poster tool that exists, and `GraphGuideMcpToolsTest` fails if the graph guide stops documenting any `create_graph` / `update_graph` style argument, chart type or palette (keep the guide and the tools in step); startup fails if the file is missing
or too long for one result (60 000 chars). Planned, not built: MCP `prompts`/`resources` and a Claude skill/plugin zip serving the same text.

### Stale tool lists ("the tool isn't available in this session")

An MCP client reads `tools/list` once, when it connects, and this server is stateless (no stream to push `tools/list_changed`), so a Claude session
started before a tool was added never sees it, even though the server has it. `whoami` therefore returns `availableTools` (what the token can call
right now, identical to `tools/list`); if a tool named there is missing from the client's own list, the fix is to reconnect (`/mcp` in Claude Code) or start
a new session. The server's instructions tell the model this. (`whoami` itself needs the `profile:read` scope.)

### Editing rules worth knowing

- **Concurrency token (`etag`).** Every edit must quote the `etag` from `get_sketch_outline` / `list_nodes` (a content hash) and returns the new one. If the sketch changed
  meanwhile the edit is refused ("changed since you read it") instead of overwriting the user's work. Edits are serialised per sketch.
- **Not protected:** the web editor's autosave does not check etags, so an edit made while the sketch is open in the editor can be overwritten by the
  next autosave (and the editor can overwrite Claude's edit). Ask the user to close/reload the sketch first.
- **Coordinates** are slide pixels from the top-left (default slide 960×672); `x,y` is the top-left of the shape (for lines/arrows the start point; set
  `x2,y2` for the end). Colours are `#RGB`/`#RRGGBB`/`#RRGGBBAA` (`…00` = transparent).
- **Posters** are layout-managed (a section's position is a grid cell, not pixels), so use `add_poster_section` / `add_poster_text` / `remove_poster_node`;
  the grid maths is the editor's own `PosterLayoutService`. A blank poster is set up on first use. Add the title banner **last** so it spans the full width
  (it gets ~15% of the height). Text styling uses the poster's property names (colour = `textColor`, bold = `fontWeight`) — `update_nodes` maps `fill`/`align`/`fontStyle` for you.
  Shapes on posters are not available (the poster editor has no free-form shapes either). Text defaults are the editor's own (30 px body, 24 px caption on a 4608 px wide canvas), which look small: check with `render_poster` and raise `fontSize` with `update_nodes`.
- **Pictures** (`add_image`, `add_poster_image`) come from exactly one of: `fileId` (an upload, see `list_uploads`), `sourceSketchId`+`sourceSlideId` (an illustration slide, drawn as a PNG at `dpi`), or `graphId` (re-drawn from its data at `dpi`, or `graphImage:"saved"` for its stored preview). Slides and graphs go through `ImageImportService`, the web app's own import code, so the same checks apply (EDIT on the target, VIEW on the source, plan DPI cap, storage quota, import rate limit) and the result is a NEW upload that shares nothing with its source. An upload must be the caller's own readable PNG/JPEG/WebP (SVG is refused). A picture from outside SciSketch has to be uploaded by the user in the Uploads panel first: a file attached to a chat cannot be passed through a tool, and there is deliberately **no import-from-URL** (that would let injected text make the server fetch arbitrary addresses). Poster frames default to `fit: contain`. `SceneGraphImageInliner` resolves both illustration `image` nodes and poster `imageContainer` frames for the headless renderer (previously poster frames were skipped, which also left poster exports with empty frames).
- **Poster styling** (`style_poster`, `style_poster_node`) writes the same properties the editor's side bar does: a theme sets section `fillColor`/`headerColor`/`headerTextColor`, the banner's `fillColor`/`textColor` and the canvas `colour`; text boxes use `backgroundFill` and `paddingTop/Right/Bottom/Left` (stored in px, tools take inches); sections use `contentMargin`/`headerHeight`. A header's own `textColor` wins over its section's `headerTextColor` in the renderer, so the tools set both. Bulk text styling skips text on the title banner. `update_nodes` refuses non-text poster nodes (it used to accept a `fill` on a section and silently change nothing).
- **Text padding:** `padding` (all sides) or `paddingTop/Right/Bottom/Left` on `style_poster_node`, and `textPadding` / `textPaddingX` / `textPaddingY` on `style_poster`, all in inches (the editor's Inner Padding is the same property in px). Text that runs past the right edge of its box was NOT a padding problem: Konva wrapped it with fallback-font metrics before Roboto finished loading, then drew it in the wider real font. `TextNode.tsx` and `ExportRendererPage.jsx` now re-wrap once the exact face has loaded (editor, thumbnails, `render_poster` and exports).
- **Pen drawing** (`draw_paths`) writes the node the editor's pen creates (`CanvasArea.finalizePenDrawing`): `type: path`, transform at the strokes' top-left, `properties.segments` (anchors with handles RELATIVE to their anchor), `closed`, derived `pathData`, `width`/`height` of the anchor box, `fill` null for open strokes. `scene/PenPaths.java` ports the editor's `PathGeometry.js` (segments to path string, and a full SVG path parser: M L H V C S Q T A Z, relative forms, arcs to cubics), pinned to the real JS by `PenPathsParityTest` with fixtures in `src/test/resources/pen-parity` (regenerate `expected.json` with `generate_expected.mjs` after changing `PathGeometry.js`). Limits: 25 strokes and 120 nodes per call, 2000 anchors and 20000 chars per path, coordinates within +/-20000 px. `update_nodes` restyles and moves a pen path but refuses `width`/`height` (the geometry would not change); redraw with `scale` instead. No pen on posters: draw on an illustration and import it.
- **Proteins (PDB)** reuse the editor's own pipeline instead of a second renderer: `scisketch-client/src/features/pdb/molstarPipeline.js` (the Mol* component split, style/colour/border/shading code, moved verbatim out of `ProteinViewerModal`) and `proteinStyleOptions.js` (the option keys) are shared by the in-app viewer and a headless page, `/protein-renderer` (`ProteinRendererPage`), which the platform service (`POST /internal/proteins/render`, `ProteinRenderer`, Playwright + SwiftShader WebGL, max 2 concurrent) drives. Spring downloads the mmCIF from RCSB itself (`PdbRcsbClient`: only the three configured RCSB hosts, 4-character ids validated before use, 25 MB cap, small cache) and sends the text, so the renderer needs no network. There is no URL or file input (no SSRF/exfiltration channel); uploading your own PDB file stays a web-UI feature. A renders takes ~5-25 s (software GL). `ProteinMcpToolsTest` pins the style choices to the client's `proteinStyleOptions.js` (regenerate `src/test/resources/protein-parity/expected.json` with `generate_expected.mjs`). Platform setting `FRONTEND_PROTEIN_RENDERER_URL` overrides the page address (default: the export renderer's origin).
  A placed protein is the editor's object: an image node with `isPdb`, `pdbId` (plus `proteinId`, the link back to its saved structure) backed by a `protein_recent` row, so the editor's PDB panel lists and re-edits it. `update_protein` merges the given fields over the style it was saved with, draws again, saves a NEW structure and swaps the node's picture in place (the old one stays in Recents, because other sketches may still use it). Fixed on the way: `ProteinController.deleteRecent` deleted the image files before the row that references them, so deleting a saved protein always failed with a 500 (editor included).
- **Slides** (`move_slide`, `duplicate_slide`, `set_slide_background`, `set_slide_size`, `remove_slide`; logic in `scene/SlideOps`, mirroring the editor's `slidesReducer`) change only what a saved illustration actually keeps: each slide's `title`, `colour` and scene graph, and the list order (`order` is re-derived on load). The canvas size is document-wide (the editor re-reads the root `width`/`height` for every slide on load), so `set_slide_size` sets it on the root and on every slide; with `applyTo: slide` (the bar's Apply to All Slides turned off) only that slide's own size changes and the root is left alone. The editor's HYDRATE used to ignore a slide's own size on reload (it re-read the sketch-wide one), which made a resize from the canvas bar, and per-slide sizes, revert; `slidesReducer.js` now prefers the slide's own size. Background image and Preview in the bar are poster-only (see `set_poster_canvas` / `set_poster_background_image`). Which slide is "active" is not persisted (a sketch always opens on its first slide), so there is no tool for it. `get_sketch_outline` now reports each slide's `position`, `colour`, `width` and `height`. A background colour also becomes the document default that new slides start with (the editor's CHANGE_SLIDE_COLOUR does the same). Resizing does not scale objects; it shifts them by `keepContent` (every top-level object by its transform, lines included).
- **Linting** (`lint_slide`; also the editor's top-bar lint button): the rules exist in TWO implementations kept identical by a parity test. **Java** `lint/SlideLint` (pure, no I/O) serves MCP; the **client port** `scisketch-client/src/features/sketch/lint/slideLint.js` serves the editor. Both read one shared definition, `src/main/resources/lint/rules.json` (tunables per rule; keys ending `Px` scale with canvas width / 960; message keys), which the server also serves at `GET /lint/v1/rules` (public) so the client never copies numbers. Issues carry an i18n message KEY + params (`lint.*` in en/ta/hi), not prose: the editor renders them with `t()`, MCP renders the English template (`LintMessages`), and `LintConfigTest` checks every declared key exists in all three locales with the same placeholders. **`LintParityTest`** runs the fixtures in `src/test/resources/lint-parity/` (hand-made scenarios + 150 seeded random slides, every rule exercised) through both and compares rule, severity, node ids, keys, params, regions and fixes; after changing EITHER side or `rules.json` run `node generate_expected.mjs` there (it runs the real client code and rewrites `fixtures.json` + `expected.json`) and fix whichever side disagrees. The geometry comes from the real renderer, not a guess: `features/sketch/lint/measureSlide.js` (shared by the headless export renderer, via the platform's `POST /internal/slides/measure`, and by the editor) reads per object the drawn bounds (wrapped text, rotation, groups; strokes excluded except on thin lines), draw order, and per text its font, wrapped lines, widest line and the colour really behind it (render with all text hidden, one `getImageData`). Rules: `out-of-bounds`, `text-covered` (a later opaque shape hides text), `text-overlap`, `text-overflow` (spilling out of the card it starts in), `low-contrast` (WCAG 4.5:1, 3:1 large), `font-too-small`, `dangling-arrow`, `near-edge`, `narrow-text`, `empty-text`, `placeholder-text`, `shape-overlap` (partial only), `near-miss-alignment`, `tiny-object`, `many-fonts`, `dense-slide`. Fixes are `update_nodes` arguments (suggestions: check them against the picture). The `low-contrast` text colour is computed, not picked from black/white: `Colours.suggest` / client `suggestColour` keep the text's own hue and saturation and move only its HSL lightness (0.5% steps, whichever direction needs the smaller change) until the exact WCAG ratio reaches the need plus a 0.1 margin, falling back to the better of `darkColour`/`lightColour` when no lightness of that hue can (all tunables in `rules.json`). Accuracy is bounded by the measured background: the average colour of the pixels behind the text, so a box straddling two very different colours is approximate. `LintAnnotator` boxes each region (red/orange/blue) and numbers it from a built-in digit bitmap (no AWT fonts). `lint_slide` is read-only, heavy bucket; `ignore`, `minFontPx`, `margin` tune it. Limits: overlap is bounding-box based, measured fonts must be installed in the renderer, "the card a text sits in" is a heuristic.
  **Editor button** (`features/sketch/components/lint/LintButton.jsx`, hook `lint/useSlideLint.js`, wired in `SketchPage` -> `TopBar`; illustration only): rescans the ACTIVE slide ~600 ms after its committed scene graph changes (drags commit on drop; the last result stays up while scanning). Green = no errors or warnings; red + radiating ripple (`.lint-button--alert` in `App.css`, off under `prefers-reduced-motion`) + count badge otherwise; info items are listed but don't redden it. The popover groups by severity, clicking an issue selects its objects on the canvas (`store/selectionRequest.js` -> `CanvasArea` `updateSelection`), "Ignore this check" is remembered per browser (`localStorage` `scisketch.lint.ignoredRules`). **Fix / Resolved / Revert:** a finding with a fix shows a Fix button; clicking applies it as ONE ordinary undoable edit (`updateSceneGraph` through `guardedDispatch`, so Ctrl+Z works too) via the pure `lint/applyFix.js`, which turns the issue's `updates` into scene-graph changes and records an undo patch (touched nodes + touched parents' child lists). The finding then moves to a **Resolved** list (kept in the hook, per slide, with its message as it was) with a Revert button that restores exactly what the fix changed and nothing the user did to other objects afterwards. Fixes are refused (button disabled) while a rescan is pending, because their targets are measured positions; position targets (`x`,`y`) are applied as a translation by (target - measured box position), so they are right for any anchor, and are refused for children of rotated/scaled groups. A fix `applyFix` can't express on that node type (e.g. resizing a circle) shows no button. The fix vocabulary beyond `update_nodes` args: `remove` (empty/placeholder text, tiny leftovers), `toFront` (covered text), `arrowEnd`/`arrowStart: none` (arrow aimed at nothing); `LintMcpTools` only offers a `fix` to the model when every key is one `update_nodes` takes (`mcpFixKeys` in rules.json). Rules with no fix: `many-fonts`, `dense-slide`, `low-contrast` busy-background, `font-too-small` on non-text, and shapes that are bigger than the canvas. Works for guests (the rules endpoint is public).
- **Slide-friendly charts** (`add_image` graph redraw, `render_graph`): a chart used to be drawn on a fixed ~9x5.5 in matplotlib figure with text in points, then scaled to the placement, which shrank its text with it (10 pt ticks on a 540 px placement came out ~6 px) and made pie labels unreadable. Now the figure is drawn AT the placed size: `PlatformRenderClient.ChartFigure` (width/height in inches = placed px / 96, `showTitle`) goes to `POST /internal/charts/render` (`figWidthIn`, `figHeightIn`, `showTitle`; 2-20 in) where `services/charts/style.figure_override` carries it to every builder through context variables (like the dpi): builders read their size via `fig_size((w, h))` (a lone width keeps the builder's proportions) and draw titles via `set_chart_title`. So text keeps its real point size (1 pt = 1.33 px). `add_image` (illustration) does it by default (`graphFit` `placement`, `native` = the old way): the figure is the placed width/height (480 px wide when neither is given; a lone height draws by height), and with BOTH width and height the picture is placed INSIDE that box with its own proportions (the figure is tight-cropped, stretching it would distort the text). `showChartTitle: no` (add_image, add_poster_image, render_graph) leaves the title out at render time (nothing is stored: the graph's own title setting is unchanged, `title: \" \"` still falls back to the graph name). `render_graph` takes `placeWidth` / `placeHeight` to preview the same drawing. Pie/donut slice labels and percentages now follow `tickFontSize` (they ignored it). The editor's own chart requests and `GraphChartRequest` (parity with the client) are untouched. Not done: vector charts; poster frames (their size is the section's, not ours to know here) still use the default drawing.
- **Seeing:** `render_graph` draws via the same chart service as the editor, from a Java port of the client's request builder (`GraphChartRequest`),
  pinned to the JavaScript original by `GraphChartRequestParityTest` (42 fixtures; regenerate with `src/test/resources/graph-parity/generate_expected.mjs` after any client change).
  `render_slide` uses the platform service the web export uses. Both return PNG as MCP image content (capped at 2 MB).
- **Graphs:** `create_graph`/`update_graph` write the same records the graph editor reads. Column names are checked against the dataset, and each chart type must have the columns the editor needs (column and barh need `xAxis`+`yAxes`; box/violin need an `xAxis`; pie/donut need `category`+`value`; heatmap/well_plate need `xAxis`+`yAxes`+`value`), otherwise the tool says what is missing instead of saving a graph the editor cannot finish. A one-series `column` / `barh` chart is drawn in one colour unless a multi-colour palette was chosen (`barColor` or the editor's "One colour for all bars" store a palette with a single entry). `barh` (horizontal bar) draws the first dataset row at the top, with the category column on the vertical axis and the value column along the bottom. Sample data to try them: `sample-data/` at the workspace root.
  The graph editor only draws a graph's preview when the user acts in it (Continue, a style change), never just by opening it, so a graph without a stored picture shows "No graph image available". Therefore `create_graph` and `update_graph` draw and store the preview themselves after the change is committed (best effort: the result's `previewImage` says whether it worked); `save_graph_preview` redraws one on demand, e.g. for graphs made before this.
- Locked objects are never changed; the structural root node is never touched; each slide is capped at 3000 objects, each sketch at 50 slides.

## How it is secured

| Layer | What |
| :--- | :--- |
| Auth | Only `Bearer sk_sci_…` tokens (`ApiTokenAuthFilter`); a browser session cookie is refused (403). Revocation/expiry are immediate. |
| Handler gate | `McpController` carries `@TokenScope("*")` = "any valid token may reach me". That wildcard is allowed **only** here (a test enforces it). |
| Tool scope | Each tool declares a scope; checked per call in `McpProtocol`, and hidden from `tools/list` without it. |
| Resource authz | Tools call the real controllers → `AccessControlService` (owner / shares / folders) still runs. |
| Transport | Origin allow-list (`mcp.allowed-origins`, default none → any browser `Origin` is refused; DNS-rebinding defence), `MCP-Protocol-Version` check, 64 KB body cap, one message per POST, GET/DELETE → 405 (stateless). |
| Input | `ToolArg` declarations drive both the advertised JSON Schema and strict validation (id pattern, ranges, enums, lengths, no unknown args). |
| Output | Whitelisted, size-bounded fields (`McpBounds`); 60 000-char result cap; user text labelled as data; server instructions tell the model not to follow it; controller error messages are never relayed. |
| Limits & audit | Per-token rate limit (120/min, heavy routes 20/min) plus a tighter **30 data-changing tool calls/min**; each call is audited as `/mcp [tools/call <name> <ids…>]`. |

Kill switches: `mcp.enabled=false` makes `/mcp` 404; `mcp.write-tools-enabled=false` hides and blocks every write tool while keeping reads. Rate limit knobs: `api-token.rate-limit.write-per-minute`.

## Adding a tool

1. Add an `McpTool` to a provider bean (`ReadOnlyMcpTools`, `WriteMcpTools`, `GraphMcpTools`, or a new `McpToolProvider`): name, description, **scope**, `ToolArg`s, handler.
   The handler is `(caller, args) -> …` where `caller` is an `McpCaller(userId, tokenId, tokenName)`: almost every tool only needs `caller.userId()`; the token fields are for tools that record *which key* did something. Name the optimistic-lock value `etag`; the word "revision" is reserved for the user-facing saved versions of a sketch.
2. Call the existing controller/service method (so ownership checks and quotas apply); shape results with `McpBounds` (whitelist fields, clip text, cap lists). Never return raw entities.
3. **Write tools** use `McpTool.write(...)`: a `:write`/`:delete` scope, `destructive=true` if they overwrite or remove content, and they must be safe on their own
   (validate every value with `ToolArg`; check resource permissions in the service, not just the scope). Scene-graph changes go **only** through `SceneOps` +
   `SketchEditor` (validated ops, etag check, saved via `SketchController.syncSceneGraph` so thumbnails/metadata/file refs update).
4. New shape kind? Follow `scisketch-client/src/utils/ShapeGuide.md` first (palette `config` is the property contract), then mirror it in `SceneOps`.
5. `McpEndpointWebTest` automatically checks scope/read-only/destructive consistency, forbids sharing/publishing/account tool names, and calls every tool.

## Tests

`McpProtocolTest` (protocol, scopes, validation, rate limit, error hygiene), `SceneOpsTest` (node formats, geometry, locks, posters), `SceneGraphSummarizerTest`,
and `McpEndpointWebTest` (real HTTP + real Postgres: auth, scopes, resource permissions, etag conflicts, folders, illustration editing, view-only shares,
posters, graphs, revocation, audit, design guardrails).
