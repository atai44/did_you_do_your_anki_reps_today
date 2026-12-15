package com.atai44.ankigate;

import android.app.AlertDialog;
import android.app.role.RoleManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.*;
import androidx.appcompat.app.AppCompatActivity;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends AppCompatActivity {
 private static final int ANKI_PERMISSION=41, HOME_ROLE=42;
 private GateStore store; private AnkiGateway anki; private LinearLayout root; private TextView status; private long pausedAt; private ArrayList<AnkiGateway.Deck> available=new ArrayList<>();
 private int pad(){return (int)(20*getResources().getDisplayMetrics().density);}
 @Override public void onCreate(Bundle state){super.onCreate(state);store=new GateStore(this);anki=new AnkiGateway(this);draw();}
 @Override public void onResume(){super.onResume();if(root!=null){boolean completed=checkReview();if(store.gateEnabled()&&!completed&&!store.awaitingReview()&&pausedAt>0&&System.currentTimeMillis()-pausedAt>2000)store.requireReview();draw();}}
 @Override public void onPause(){pausedAt=System.currentTimeMillis();super.onPause();}
 private TextView text(String value,float size){TextView v=new TextView(this);v.setText(value);v.setTextSize(size);v.setTextColor(getColor(R.color.ink));v.setPadding(0,pad()/3,0,pad()/3);return v;}
 private Button button(String value){Button b=new Button(this);b.setText(value);b.setAllCaps(false);return b;}
 private void base(){ScrollView s=new ScrollView(this);root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(pad(),pad(),pad(),pad());s.addView(root);setContentView(s);}
 private void draw(){if(store.gateEnabled()&&store.awaitingReview())drawGate();else if(store.setupComplete())drawHome();else drawSetup();}
 private void drawSetup(){base();root.addView(text("Anki Gate",26));if(!hasAnkiPermission()){root.addView(text("Step 1 of 3",13));root.addView(text("Connect to AnkiDroid",20));root.addView(text("Allow access so Anki Gate can list decks and verify a real review.",14));Button allow=button("Allow AnkiDroid access");allow.setOnClickListener(v->requestAnkiPermission());root.addView(allow);return;}root.addView(text("Step 2 of 3",13));root.addView(text("Choose your decks",20));root.addView(text("Add decks in the order you want to review them.",14));Spinner picker=new Spinner(this);root.addView(picker);loadDecks(picker);Button add=button("Add selected deck");add.setOnClickListener(v->{AnkiGateway.Deck d=(AnkiGateway.Deck)picker.getSelectedItem();if(d!=null){store.addDeck(d.id);draw();}});root.addView(add);root.addView(text(queueText(),14));if(store.deckId()==0)return;if(!store.handoffVerified()){root.addView(text("Step 3 of 3",13));root.addView(text("Test AnkiDroid before enabling any gate.",16));Button test=button("Start test review");test.setOnClickListener(v->startHandoffTest());root.addView(test);return;}Button done=button("Finish setup");done.setOnClickListener(v->{store.finishSetup();drawHome();});root.addView(done);}
 private void drawHome(){try{available=new ArrayList<>(anki.decks());}catch(Exception ignored){}base();root.addView(text("Anki Gate",26));status=text("",17);root.addView(status);updateStatus();Button review=button("Open AnkiDroid review");review.setOnClickListener(v->openReview());root.addView(review);root.addView(text(queueText(),14));if(store.handoffVerified()){Button enable=button("Enable after-unlock gate");enable.setOnClickListener(v->confirmGate());root.addView(enable);}Button settings=button("Change setup");settings.setOnClickListener(v->{store.restartSetup();draw();});root.addView(settings);}
 private void drawGate(){base();root.addView(text("Anki Gate",26));root.addView(text("ONE ANKI REVIEW REQUIRED",17));root.addView(text(queueText(),14));Button review=button("Open AnkiDroid review");review.setOnClickListener(v->openReview());root.addView(review);Button escape=button("Emergency exit: change Home app");escape.setOnClickListener(v->new AlertDialog.Builder(this).setTitle("Pause gate?").setMessage("This opens Android's Home-app settings so you can restore your regular launcher.").setNegativeButton("Keep gate",null).setPositiveButton("Open settings",(d,w)->{store.disableGate();startActivity(new Intent(Settings.ACTION_HOME_SETTINGS));}).show());root.addView(escape);}
 private boolean hasAnkiPermission(){return android.os.Build.VERSION.SDK_INT<23||checkSelfPermission(AnkiGateway.PERMISSION)==PackageManager.PERMISSION_GRANTED;}
 private void requestAnkiPermission(){if(hasAnkiPermission())draw();else requestPermissions(new String[]{AnkiGateway.PERMISSION},ANKI_PERMISSION);}
 @Override public void onRequestPermissionsResult(int request,String[] p,int[] r){super.onRequestPermissionsResult(request,p,r);if(request==ANKI_PERMISSION)draw();}
 private void loadDecks(Spinner picker){try{available=new ArrayList<>(anki.decks());picker.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,available));}catch(Exception e){Toast.makeText(this,"AnkiDroid access was not available.",Toast.LENGTH_LONG).show();}}
 private String queueText(){List<Long> ids=store.deckIds();if(ids.isEmpty())return "No decks selected.";StringBuilder names=new StringBuilder("Review order: ");for(long id:ids)for(AnkiGateway.Deck d:available)if(d.id==id){if(names.charAt(names.length()-1)!=' ')names.append(" → ");names.append(d.name);}return names.toString();}
 private void startHandoffTest(){long deck=store.deckId();try{store.beginHandoffTest(anki.totalReps(deck));anki.openReviewer(deck);}catch(Exception e){Toast.makeText(this,"The AnkiDroid test could not start.",Toast.LENGTH_LONG).show();}}
 private boolean checkReview(){long baseline=store.baselineReps(),deck=store.deckId();if(!store.awaitingReview()||deck==0||baseline==Long.MAX_VALUE)return false;try{if(anki.reviewCompletedSince(baseline,deck)){store.completeReview();if(store.testingHandoff())store.finishHandoffTest();else store.advanceDeck();return true;}}catch(Exception ignored){}return false;}
 private void updateStatus(){status.setText(store.awaitingReview()?"ONE ANKI REVIEW REQUIRED":"Review complete");}
 private void openReview(){long deck=store.deckId();if(deck==0){Toast.makeText(this,"Finish setup and choose a deck first.",Toast.LENGTH_LONG).show();return;}long baseline=Long.MAX_VALUE;try{baseline=anki.totalReps(deck);}catch(Exception ignored){}try{store.beginReview(baseline);anki.openReviewer(deck);}catch(Exception e){Toast.makeText(this,"AnkiDroid could not be opened from this device.",Toast.LENGTH_LONG).show();}}
 private void confirmGate(){new AlertDialog.Builder(this).setTitle("Enable after-unlock gate?").setMessage("Only enable this after the AnkiDroid test review succeeded. An emergency exit is always shown on the gate.").setNegativeButton("Not now",null).setPositiveButton("Continue",(d,w)->requestHomeRole()).show();}
 private void requestHomeRole(){if(android.os.Build.VERSION.SDK_INT>=29){RoleManager r=getSystemService(RoleManager.class);if(r.isRoleAvailable(RoleManager.ROLE_HOME))startActivityForResult(r.createRequestRoleIntent(RoleManager.ROLE_HOME),HOME_ROLE);}}
 @Override protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);if(request==HOME_ROLE){RoleManager r=getSystemService(RoleManager.class);if(r.isRoleHeld(RoleManager.ROLE_HOME)){store.enableGate();draw();}}}
}
