package com.scisketch.render.modal;

/**
 * The small numeric codes stored in {@link UserPreference#getLanguage()} and sent over
 * the wire, rather than a BCP-47 string -- kept in exact sync with the client's
 * SUPPORTED_LOCALES ordering in I18nContext.jsx. Adding a language means adding one
 * entry here (the next integer) and one in SUPPORTED_LOCALES, in the same order.
 */
public enum Language {
    ENGLISH(1),
    TAMIL(2),
    HINDI(3);

    private final int code;

    Language(int code) {
        this.code = code;
    }

    public int getCode() {
        return code;
    }

    public static boolean isValidCode(int code) {
        for (Language l : values()) {
            if (l.code == code) return true;
        }
        return false;
    }
}
