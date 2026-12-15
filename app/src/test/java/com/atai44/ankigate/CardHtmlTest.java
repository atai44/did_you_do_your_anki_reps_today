package com.atai44.ankigate;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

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

    @Test public void nullIsEmpty() {
        assertEquals("", CardHtml.clean(null));
    }

    @Test public void labelsMatchButtonCount() {
        assertArrayEquals(new String[] {"Again", "Hard", "Good", "Easy"}, CardHtml.labels(4));
        assertArrayEquals(new String[] {"Again", "Good", "Easy"}, CardHtml.labels(3));
        assertArrayEquals(new String[] {"Again", "Good"}, CardHtml.labels(2));
    }
}
