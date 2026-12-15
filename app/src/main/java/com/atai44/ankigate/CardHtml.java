package com.atai44.ankigate;

/** Pure helpers for showing an AnkiDroid card outside AnkiDroid. */
final class CardHtml {
    private CardHtml() { }

    /**
     * Turns AnkiDroid's rendered card HTML into the simple HTML a TextView can show:
     * drops styles, scripts and audio tags, shows furigana as base(reading), marks images
     * (AnkiDroid's media folder isn't readable by other apps) and turns the answer
     * divider into a line.
     */
    static String clean(String html) {
        if (html == null) return "";
        return html
                .replaceAll("(?is)<(style|script)\\b[^>]*>.*?</\\1\\s*>", "")
                .replaceAll("\\[(?:sound|anki:play):[^\\]]*\\]", "")
                .replaceAll("(?is)<rp\\b[^>]*>.*?</rp\\s*>", "")
                .replaceAll("(?is)<rt\\b[^>]*>(.*?)</rt\\s*>", "($1)")
                .replaceAll("(?i)<img\\b[^>]*>", "[image]")
                .replaceAll("(?i)<hr\\b[^>]*>", "<br>――――<br>")
                .trim();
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
