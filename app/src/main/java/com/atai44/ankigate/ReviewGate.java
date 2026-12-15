package com.atai44.ankigate;

/** A recorded AnkiDroid review must advance the deck's total card repetition count. */
final class ReviewGate {
 private ReviewGate() { }
 static boolean completed(long before, long after) { return before != Long.MAX_VALUE && after > before; }
}
