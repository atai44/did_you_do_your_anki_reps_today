package com.atai44.ankigate;

/** Pure helpers for showing an AnkiDroid card outside AnkiDroid. */
final class CardHtml {
    private CardHtml() { }

    /**
     * The page AnkiDroid's own reviewer builds around a card (see its card_template.html):
     * the note type's CSS, {@code body.card.cardN} (+ night-mode classes) and {@code #qa}, so
     * templates, styling and scripts behave as they do in AnkiDroid.
     */
    static String page(String html, String css, int ord, boolean night, boolean answer) {
        String bodyClass = "card card" + (ord + 1) + (night ? " nightMode night_mode" : "");
        return "<!doctype html><html class=\"mobile android linux js\"><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
                + "<style>body{margin:0;padding:0;overflow-wrap:break-word}#content{margin:.5em}"
                + "li{text-align:start}pre{text-align:left}img,video{max-width:100%}"
                + "body.night_mode{color:white;background-color:black}.nightMode .latex{filter:invert(100%)}</style>"
                + "<style>" + (css == null ? "" : css) + "</style>"
                // Pictures live in AnkiDroid's private media folder; show a marker instead of a broken image.
                + "<script>addEventListener('error',function(e){var t=e.target;if(t&&t.tagName==='IMG'){"
                + "t.replaceWith(document.createTextNode('[image]'))}},true);</script>"
                + "</head><body class=\"" + bodyClass + "\"><div id=\"content\" dir=\"auto\"><div id=\"qa\">"
                + stripSounds(html)
                + "</div></div>"
                + (answer ? "<script>var a=document.getElementById('answer');if(a)a.scrollIntoView();</script>" : "")
                + "</body></html>";
    }

    /** Audio can't play outside AnkiDroid, so drop [sound:…] tags instead of showing them as text. */
    static String stripSounds(String html) {
        if (html == null) return "";
        return html.replaceAll("\\[(?:sound|anki:play):[^\\]]*\\]", "");
    }

    /**
     * Fallback only (if the WebView is unavailable or its renderer dies): turns the card
     * HTML into the simple HTML a TextView can show:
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
