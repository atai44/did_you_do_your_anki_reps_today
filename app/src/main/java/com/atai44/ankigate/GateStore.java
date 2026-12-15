package com.atai44.ankigate;

import android.content.Context;
import android.content.SharedPreferences;

/** State only: the collection remains owned by AnkiDroid. */
public final class GateStore {
 private final SharedPreferences p;
 GateStore(Context context) { p=context.getSharedPreferences("gate",Context.MODE_PRIVATE); }
 boolean awaitingReview(){ return p.getBoolean("awaiting",true); }
 void requireReview(){ p.edit().putBoolean("awaiting",true).apply(); }
 void completeReview(){ p.edit().putBoolean("awaiting",false).apply(); }
 long deckId(){ return p.getLong("deck_id",0); }
 void setDeck(long id,String name){ p.edit().putLong("deck_id",id).putString("deck_name",name).apply(); }
 void beginReview(long reps){ p.edit().putBoolean("awaiting",true).putLong("baseline",reps).apply(); }
 long baselineReps(){ return p.getLong("baseline",Long.MAX_VALUE); }
}
