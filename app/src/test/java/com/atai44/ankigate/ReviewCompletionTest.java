package com.atai44.ankigate;

import org.junit.Test;
import static org.junit.Assert.*;

public class ReviewCompletionTest {
 @Test public void needsStrictlyMoreRecordedReviews(){ assertTrue(ReviewGate.completed(11,12)); assertFalse(ReviewGate.completed(11,11)); }
 @Test public void cannotCompleteWithoutAnkiBaseline(){ assertFalse(ReviewGate.completed(Long.MAX_VALUE,Long.MAX_VALUE)); }
}
