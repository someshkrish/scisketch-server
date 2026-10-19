package com.scisketch.render.modal;

/** How a note got into SciSketch. Stored in {@code notes.captured_via}. */
public enum NoteSource {
    WEB_APP,
    /** The browser extension (selection, link, page). */
    EXTENSION,
    /** The button the extension adds next to an AI answer. */
    EXT_AI_BUTTON,
    /** An agent through MCP; the text may have been re-typed, so such notes are not verbatim. */
    MCP,
    IMPORT
}
