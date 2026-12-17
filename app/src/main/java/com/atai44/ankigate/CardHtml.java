package com.atai44.ankigate;

/** Pure helpers for showing an AnkiDroid card outside AnkiDroid. */
final class CardHtml {
    private CardHtml() { }

    private static final java.util.regex.Pattern SOUND = java.util.regex.Pattern.compile("\\[sound:([^\\]]*)\\]");
    /** Links the play buttons use; the overlay catches them instead of navigating. */
    static final String PLAY_URL = Media.BASE_URL + "_ankijail/play/";

    /**
     * The page AnkiDroid's own reviewer builds around a card (see its card_template.html):
     * the note type's CSS, {@code body.card.cardN} (+ night-mode classes) and {@code #qa}, so
     * templates, styling and scripts behave as they do in AnkiDroid. Audio tags become play
     * buttons, numbered in the order of {@link #sounds}.
     */
    static String page(String html, String css, int ord, boolean night, boolean answer) {
        String bodyClass = "card card" + (ord + 1) + (night ? " nightMode night_mode" : "");
        return "<!doctype html><html class=\"mobile android linux js\"><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
                + "<style>body{margin:0;padding:0;overflow-wrap:break-word}#content{margin:.5em}"
                + "li{text-align:start}pre{text-align:left}img,video{max-width:100%}"
                + "body.night_mode{color:white;background-color:black}.nightMode .latex{filter:invert(100%)}"
                + ".replay-button{display:inline-block;text-decoration:none;font-size:1.2em;padding:.1em .3em;color:inherit}</style>"
                + "<style>" + (css == null ? "" : css) + "</style>"
                // A picture that can't be loaded shows a marker instead of a broken image.
                + "<script>addEventListener('error',function(e){var t=e.target;if(t&&t.tagName==='IMG'){"
                + "t.replaceWith(document.createTextNode('[image]'))}},true);</script>"
                + "</head><body class=\"" + bodyClass + "\"><div id=\"content\" dir=\"auto\"><div id=\"qa\">"
                + playButtons(html)
                + "</div></div>"
                + (answer ? "<script>var a=document.getElementById('answer');if(a)a.scrollIntoView();</script>" : "")
                + "</body></html>";
    }

    /** The audio files a side refers to, in order. */
    static java.util.List<String> sounds(String html) {
        java.util.ArrayList<String> out = new java.util.ArrayList<>();
        if (html == null) return out;
        java.util.regex.Matcher m = SOUND.matcher(html);
        while (m.find()) out.add(unescape(m.group(1)));
        return out;
    }

    /**
     * How many of the answer side's sounds merely repeat the question (the answer usually
     * includes the whole front). Like Anki, those aren't played again automatically.
     */
    static int repeatedSounds(java.util.List<String> question, java.util.List<String> answer) {
        if (answer.size() < question.size()) return 0;
        for (int i = 0; i < question.size(); i++) if (!question.get(i).equals(answer.get(i))) return 0;
        return question.size();
    }

    private static String playButtons(String html) {
        if (html == null) return "";
        java.util.regex.Matcher m = SOUND.matcher(html);
        StringBuffer out = new StringBuffer();
        int n = 0;
        while (m.find()) {
            m.appendReplacement(out, java.util.regex.Matcher.quoteReplacement(
                    "<a class=\"replay-button soundLink\" href=\"" + PLAY_URL + (n++) + "\">\u25B6</a>"));
        }
        m.appendTail(out);
        return out.toString().replaceAll("\\[anki:play:[^\\]]*\\]", "");
    }

    private static String unescape(String s) {
        return s.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&nbsp;", " ");
    }

    /** Button colours, as in AnkiDroid. */
    static int color(String label) {
        switch (label) {
            case "Again": return 0xFFC62828;
            case "Hard": return 0xFF5F6368;
            case "Easy": return 0xFF1565C0;
            default: return 0xFF2E7D32;
        }
    }

    /** Drops [sound:…] tags (used where there's nothing to play them with). */
    static String stripSounds(String html) {
        if (html == null) return "";
        return html.replaceAll("\\[(?:sound|anki:play):[^\\]]*\\]", "");
    }

    /**
     * Fallback only (if the WebView is unavailable or its renderer dies): turns the card
     * HTML into the simple HTML a TextView can show:
     * drops styles, scripts and audio tags, shows furigana as base(reading), marks images
     * and turns the answer divider into a line.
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
