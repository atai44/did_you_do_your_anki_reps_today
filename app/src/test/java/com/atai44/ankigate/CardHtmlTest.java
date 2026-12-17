package com.atai44.ankigate;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import org.junit.Test;

public class CardHtmlTest {
    @Test public void dropsAudioTags() {
        assertEquals("<b>hola</b>", CardHtml.clean("<b>hola</b> [sound:hola.mp3][anki:play:q:0]"));
    }

    @Test public void keepsOrdinaryBrackets() {
        assertEquals("[x] and [y]", CardHtml.clean("[x] and [y]"));
    }

    @Test public void dropsStylesAndScripts() {
        assertEquals("front", CardHtml.clean("<style>.card{color:red}</style>front<SCRIPT type='x'>alert(1)</script>"));
    }

    @Test public void furiganaBecomesParentheses() {
        assertEquals("<ruby>漢字(かんじ)</ruby>", CardHtml.clean("<ruby>漢字<rp>(</rp><rt>かんじ</rt><rp>)</rp></ruby>"));
    }

    @Test public void imagesAreMarkedAndDividerIsALine() {
        assertEquals("[image]<br>――――<br>back", CardHtml.clean("<img src=\"a.png\"><hr id=answer>back"));
    }

    @Test public void pageMatchesAnkiDroidsCardPage() {
        String p = CardHtml.page("<b>front</b>[sound:a.mp3]", ".card{color:red}", 1, false, false);
        assertTrue(p.contains("<style>.card{color:red}</style>"));
        assertTrue(p.contains("<body class=\"card card2\">"));
        assertTrue(p.contains("<div id=\"qa\"><b>front</b><a class=\"replay-button soundLink\" href=\"" + CardHtml.PLAY_URL + "0\">"));
        assertFalse(p.contains("[sound:"));
        assertFalse(p.contains("scrollIntoView"));
    }

    @Test public void nightModeAndAnswerScroll() {
        String p = CardHtml.page("x", "", 0, true, true);
        assertTrue(p.contains("<body class=\"card card1 nightMode night_mode\">"));
        assertTrue(p.contains("scrollIntoView"));
    }

    @Test public void nullIsEmpty() {
        assertEquals("", CardHtml.clean(null));
    }

    @Test public void labelsMatchButtonCount() {
        assertArrayEquals(new String[] {"Again", "Hard", "Good", "Easy"}, CardHtml.labels(4));
        assertArrayEquals(new String[] {"Again", "Good", "Easy"}, CardHtml.labels(3));
        assertArrayEquals(new String[] {"Again", "Good"}, CardHtml.labels(2));
    }

    @Test public void soundsAreListedInOrder() {
        assertEquals(Arrays.asList("a.mp3", "b &c.ogg"), CardHtml.sounds("x [sound:a.mp3] y [sound:b &amp;c.ogg]"));
        assertEquals(Collections.emptyList(), CardHtml.sounds(null));
    }

    @Test public void answerDoesNotReplayTheQuestionsSounds() {
        assertEquals(1, CardHtml.repeatedSounds(Arrays.asList("q.mp3"), Arrays.asList("q.mp3", "a.mp3")));
        assertEquals(0, CardHtml.repeatedSounds(Arrays.asList("q.mp3"), Arrays.asList("a.mp3")));
        assertEquals(0, CardHtml.repeatedSounds(Collections.emptyList(), Arrays.asList("a.mp3")));
    }
}
