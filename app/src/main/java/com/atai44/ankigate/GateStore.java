package com.atai44.ankigate;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.List;

/** Local gate state only. The user's collection remains owned by AnkiDroid. */
public final class GateStore {
 private final SharedPreferences p;
 GateStore(Context context) { p=context.getSharedPreferences("gate",Context.MODE_PRIVATE); }
 boolean setupComplete(){ return p.getBoolean("setup_complete",false); }
 boolean handoffVerified(){ return p.getBoolean("handoff_verified",false); }
 void verifyHandoff(){ p.edit().putBoolean("handoff_verified",true).apply(); }
 boolean testingHandoff(){ return p.getBoolean("testing_handoff",false); }
 void beginHandoffTest(long reps){ p.edit().putBoolean("testing_handoff",true).putBoolean("awaiting",true).putLong("baseline",reps).apply(); }
 void finishHandoffTest(){ p.edit().putBoolean("testing_handoff",false).putBoolean("handoff_verified",true).apply(); }
 boolean gateEnabled(){ return p.getBoolean("gate_enabled",false); }
 void enableGate(){ p.edit().putBoolean("gate_enabled",true).apply(); }
 void disableGate(){ p.edit().putBoolean("gate_enabled",false).apply(); }
 void finishSetup(){ p.edit().putBoolean("setup_complete",true).apply(); }
 void restartSetup(){ p.edit().putBoolean("setup_complete",false).apply(); }
 boolean awaitingReview(){ return p.getBoolean("awaiting",true); }
 void requireReview(){ p.edit().putBoolean("awaiting",true).apply(); }
 void completeReview(){ p.edit().putBoolean("awaiting",false).apply(); }
 List<Long> deckIds(){ String raw=p.getString("deck_ids",""); ArrayList<Long> ids=new ArrayList<>(); for(String value:raw.split(",")) if(!value.isEmpty()) ids.add(Long.parseLong(value)); return ids; }
 long deckId(){ List<Long> ids=deckIds(); return ids.isEmpty()?0:ids.get(0); }
 void addDeck(long id){ List<Long> ids=deckIds(); if(!ids.contains(id)) ids.add(id); save(ids); }
 void clearDecks(){ p.edit().remove("deck_ids").apply(); }
 void advanceDeck(){ List<Long> ids=deckIds(); if(ids.size()>1){ ids.add(ids.remove(0)); save(ids); } }
 private void save(List<Long> ids){ StringBuilder raw=new StringBuilder(); for(long id:ids){ if(raw.length()>0) raw.append(','); raw.append(id); } p.edit().putString("deck_ids",raw.toString()).apply(); }
 void beginReview(long reps){ p.edit().putBoolean("awaiting",true).putLong("baseline",reps).apply(); }
 long baselineReps(){ return p.getLong("baseline",Long.MAX_VALUE); }
}
