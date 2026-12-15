package com.atai44.ankigate;

import android.app.role.RoleManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import androidx.appcompat.app.AppCompatActivity;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends AppCompatActivity {
 private static final int ANKI_PERMISSION=41, HOME_ROLE=42;
 private GateStore store; private AnkiGateway anki; private LinearLayout root; private TextView status; private ArrayList<AnkiGateway.Deck> available=new ArrayList<>();
 private int pad(){return (int)(20*getResources().getDisplayMetrics().density);}
 @Override public void onCreate(Bundle state){super.onCreate(state);store=new GateStore(this);anki=new AnkiGateway(this);draw();}
 @Override public void onResume(){super.onResume();if(root!=null&&store.setupComplete()) checkReview();}
 private TextView text(String value,float size){TextView v=new TextView(this);v.setText(value);v.setTextSize(size);v.setTextColor(getColor(R.color.ink));v.setPadding(0,pad()/3,0,pad()/3);return v;}
 private Button button(String value){Button b=new Button(this);b.setText(value);b.setAllCaps(false);return b;}
 private void base(){ScrollView s=new ScrollView(this);root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(pad(),pad(),pad(),pad());s.addView(root);setContentView(s);}
 private void draw(){if(store.setupComplete()) drawHome();else drawSetup();}
 private void drawSetup(){base();root.addView(text("Anki Gate",26)); if(!hasAnkiPermission()){root.addView(text("Step 1 of 3",13));root.addView(text("Connect to AnkiDroid",20));root.addView(text("Allow access so Anki Gate can list your decks and verify one real review.",14));Button allow=button("Allow AnkiDroid access");allow.setOnClickListener(v->requestAnkiPermission());root.addView(allow);return;} root.addView(text("Step 2 of 3",13));root.addView(text("Choose your decks",20));root.addView(text("Add decks in the order you want to review them. Each completed gate rotates to the next deck.",14)); Spinner spinner=new Spinner(this);root.addView(spinner); loadDecks(spinner);Button add=button("Add selected deck");add.setOnClickListener(v->{AnkiGateway.Deck d=(AnkiGateway.Deck)spinner.getSelectedItem();if(d!=null){store.addDeck(d.id);draw();}});root.addView(add);root.addView(text(queueText(),14)); if(store.deckId()!=0){Button next=button("Continue");next.setOnClickListener(v->drawHomeSetup());root.addView(next);}}
 private void drawHomeSetup(){base();root.addView(text("Step 3 of 3",13));root.addView(text("Use Anki Gate after unlock",20));root.addView(text("Make Anki Gate your Home app. Android will show it after you unlock your phone.",14));Button home=button("Make Anki Gate the Home app");home.setOnClickListener(v->requestHomeRole());root.addView(home);Button done=button("Finish setup");done.setOnClickListener(v->{store.finishSetup();drawHome();});root.addView(done);}
 private void drawHome(){try{available=new ArrayList<>(anki.decks());}catch(Exception ignored){}base();root.addView(text("Anki Gate",26));status=text("",17);root.addView(status);updateStatus();Button review=button("Open AnkiDroid review");review.setOnClickListener(v->openReview());root.addView(review);root.addView(text(queueText(),14));Button settings=button("Change setup");settings.setOnClickListener(v->{store.restartSetup();draw();});root.addView(settings);}
 private boolean hasAnkiPermission(){return android.os.Build.VERSION.SDK_INT<23||checkSelfPermission(AnkiGateway.PERMISSION)==PackageManager.PERMISSION_GRANTED;}
 private void requestAnkiPermission(){if(hasAnkiPermission()){draw();}else requestPermissions(new String[]{AnkiGateway.PERMISSION},ANKI_PERMISSION);}
 @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] results){super.onRequestPermissionsResult(request,permissions,results);if(request==ANKI_PERMISSION)draw();}
 private void requestHomeRole(){if(android.os.Build.VERSION.SDK_INT>=29){RoleManager r=getSystemService(RoleManager.class);if(r.isRoleAvailable(RoleManager.ROLE_HOME))startActivityForResult(r.createRequestRoleIntent(RoleManager.ROLE_HOME),HOME_ROLE);}}
 private void loadDecks(Spinner spinner){try{available=new ArrayList<>(anki.decks());spinner.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,available));}catch(Exception e){Toast.makeText(this,"AnkiDroid access was not available. Check its permission.",Toast.LENGTH_LONG).show();}}
 private String queueText(){List<Long> ids=store.deckIds();if(ids.isEmpty())return "No decks selected.";StringBuilder names=new StringBuilder("Review order: ");for(long id:ids){for(AnkiGateway.Deck d:available)if(d.id==id){if(names.charAt(names.length()-1)!=' ')names.append(" → ");names.append(d.name);}}return names.toString();}
 private void checkReview(){long baseline=store.baselineReps(),deck=store.deckId();if(store.awaitingReview()&&deck!=0&&baseline!=Long.MAX_VALUE)try{if(anki.reviewCompletedSince(baseline,deck)){store.completeReview();store.advanceDeck();}}catch(Exception ignored){}}
 private void updateStatus(){status.setText(store.awaitingReview()?"ONE ANKI REVIEW REQUIRED":"Review complete");}
 private void openReview(){long deck=store.deckId();if(deck==0){Toast.makeText(this,"Finish setup and choose a deck first.",Toast.LENGTH_LONG).show();return;}try{store.beginReview(anki.totalReps(deck));anki.openReviewer(deck);}catch(Exception e){Toast.makeText(this,"Could not start AnkiDroid review. Check that AnkiDroid is installed and open once.",Toast.LENGTH_LONG).show();}}
}
