package com.atai44.ankigate;

import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import java.util.ArrayList;
import java.util.List;

/** Uses AnkiDroid's published content-provider and exported review entry point. */
public final class AnkiGateway {
 public static final String PACKAGE="com.ichi2.anki";
 public static final String PERMISSION=PACKAGE+".permission.READ_WRITE_DATABASE";
 private static final Uri DECKS=Uri.parse("content://com.ichi2.anki.flashcards/decks");
 private static final Uri CARDS=Uri.parse("content://com.ichi2.anki.flashcards/cards");
 private final Context context;
 public AnkiGateway(Context context){this.context=context;}
 public static final class Deck { final long id; final String name; Deck(long id,String name){this.id=id;this.name=name;} @Override public String toString(){return name;} }
 public List<Deck> decks(){
  ArrayList<Deck> result=new ArrayList<>();
  try(Cursor c=context.getContentResolver().query(DECKS,new String[]{"deck_id","deck_name"},null,null,"deck_name ASC")){
   if(c==null) throw new IllegalStateException("No AnkiDroid provider");
   while(c.moveToNext()) result.add(new Deck(c.getLong(0),c.getString(1)));
  } return result;
 }
 public long totalReps(long deckId){
  long total=0;
  try(Cursor c=context.getContentResolver().query(CARDS,new String[]{"deck_id","reps"},null,null,null)){
   if(c==null) throw new IllegalStateException("No AnkiDroid cards");
   while(c.moveToNext()) if(c.getLong(0)==deckId) total+=c.getLong(1);
  } return total;
 }
 public boolean reviewCompletedSince(long baseline,long deckId){ return ReviewGate.completed(baseline,totalReps(deckId)); }
 public void openReviewer(long deckId){
  Intent i=context.getPackageManager().getLaunchIntentForPackage(PACKAGE);
  if(i==null) throw new IllegalStateException("AnkiDroid launcher unavailable");
  i.putExtra("EXTRA_DECK_ID",deckId); context.startActivity(i);
 }
}
