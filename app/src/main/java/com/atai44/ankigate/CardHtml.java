package com.atai44.ankigate;

/** Pure helpers for showing an AnkiDroid card outside AnkiDroid. */
final class CardHtml {
    private CardHtml() { }

    /** Audio can't be played here, so drop [sound:…] / [anki:play:…] tags instead of showing them as text. */
    static String clean(String html) {
        if (html == null) return "";
        return html.replaceAll("\\[(?:sound|anki:play):[^\\]]*\\]", "");
    }

    /** Button labels Anki uses for 2, 3 or 4 answer buttons. */
    static String[] labels(int buttons) {
        switch (buttons) {
            case 2: return new String[] {"Again", "Good"};
            case 3: return new String[] {"Again", "Good", "Easy"};
            default: return new String[] {"Again", "Hard", "Good", "Easy"};
        }
    }
}
