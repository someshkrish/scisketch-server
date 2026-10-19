package com.scisketch.render.modal;

/** What a note holds. Stored as text in {@code notes.kind} (a DB CHECK lists the same values). */
public enum NoteKind {
    /** A selection of text from a page. */
    TEXT,
    /** A bare link (no text saved). */
    LINK,
    /** A whole article saved as clean text. */
    ARTICLE,
    /** An image the user already owns (an upload), saved so it can be dropped on a slide. */
    IMAGE,
    FILE,
    TABLE,
    /** An answer copied from an AI assistant. */
    AI_ANSWER,
    /** A paper (title, authors, abstract, DOI). */
    PAPER,
    PROTEIN,
    /** Something the user typed themselves. */
    OWN
}
