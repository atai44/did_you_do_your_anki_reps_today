package com.atai44.ankigate;

import android.content.Context;
import android.content.BroadcastReceiver;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.app.role.RoleManager;
import android.content.pm.PackageManager;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

public class MainActivity extends AppCompatActivity {
    private GateStore store; private LinearLayout root; private TextView status; private AnkiGateway anki;
    private final BroadcastReceiver screenOff = new BroadcastReceiver() { @Override public void onReceive(Context c, Intent i) { store.requireReview(); } };
    private static final int ANKI_PERMISSION = 41, HOME_ROLE = 42;
    private int pad() { return (int)(20 * getResources().getDisplayMetrics().density); }
    @Override public void onCreate(Bundle b) { super.onCreate(b); store = new GateStore(this); anki = new AnkiGateway(this); ContextCompat.registerReceiver(this,screenOff,new IntentFilter(Intent.ACTION_SCREEN_OFF),ContextCompat.RECEIVER_NOT_EXPORTED); draw(); }
    @Override public void onDestroy() { unregisterReceiver(screenOff); super.onDestroy(); }
    @Override public void onResume() { super.onResume(); if (root != null) { long baseline=store.baselineReps(); long deck=store.deckId(); if (store.awaitingReview() && deck!=0 && baseline!=Long.MAX_VALUE) { try { if (anki.reviewCompletedSince(baseline,deck)) store.completeReview(); } catch (SecurityException ignored) { /* setup screen remains usable until permission is granted */ } } updateStatus(); } }
    private TextView text(String s, float size) { TextView v=new TextView(this); v.setText(s); v.setTextSize(size); v.setTextColor(getColor(R.color.ink)); v.setPadding(0,pad()/3,0,pad()/3); return v; }
    private Button button(String s) { Button b=new Button(this); b.setText(s); b.setAllCaps(false); return b; }
    private void draw() {
      ScrollView scroll=new ScrollView(this); root=new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setPadding(pad(),pad(),pad(),pad()); scroll.addView(root); setContentView(scroll);
      TextView title=text("Anki Gate",26); root.addView(title); root.addView(text("A plain home screen that opens AnkiDroid first.",14));
      status=text("",16); root.addView(status); updateStatus();
      Button review=button("Open AnkiDroid review"); review.setOnClickListener(v->openReview()); root.addView(review);
      root.addView(rule()); root.addView(text("Setup",18));
      Button permission=button("Allow AnkiDroid deck access"); permission.setOnClickListener(v->requestAnkiPermission()); root.addView(permission);
      Button home=button("Make Anki Gate the default Home app"); home.setOnClickListener(v->requestHomeRole()); root.addView(home);
      root.addView(text("After that, Android opens this screen after unlock. A screen-off event makes one Anki review due again.",13));
      root.addView(rule()); root.addView(text("Review deck",18));
      Spinner decks=new Spinner(this); root.addView(decks); Button reload=button("Load decks from AnkiDroid"); reload.setOnClickListener(v->loadDecks(decks)); root.addView(reload);
      Button choose=button("Use selected deck"); choose.setOnClickListener(v->{ AnkiGateway.Deck d=(AnkiGateway.Deck)decks.getSelectedItem(); if(d!=null){store.setDeck(d.id,d.name); store.requireReview(); updateStatus();}}); root.addView(choose);
      root.addView(text("Select the deck whose real AnkiDroid reviews satisfy the gate. The app never copies or edits your cards.",13));
    }
    private View rule(){ View v=new View(this); v.setBackgroundColor(getColor(R.color.rule)); v.setLayoutParams(new LinearLayout.LayoutParams(-1,1)); return v; }
    private void updateStatus(){ status.setText(store.awaitingReview()?"ONE ANKI REVIEW REQUIRED":"Review complete — lock the phone to require the next one"); }
    private void requestAnkiPermission(){ if(android.os.Build.VERSION.SDK_INT>=23) requestPermissions(new String[]{AnkiGateway.PERMISSION},ANKI_PERMISSION); }
    private void requestHomeRole(){ if(android.os.Build.VERSION.SDK_INT>=29){ RoleManager roles=getSystemService(RoleManager.class); if(roles.isRoleAvailable(RoleManager.ROLE_HOME)) startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_HOME),HOME_ROLE); } }
    private void loadDecks(Spinner spinner){ try { ArrayAdapter<AnkiGateway.Deck> a=new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,anki.decks()); spinner.setAdapter(a); } catch(Exception e){ Toast.makeText(this,"Install AnkiDroid and allow deck access first.",Toast.LENGTH_LONG).show(); } }
    private void openReview(){ if(store.deckId()==0){Toast.makeText(this,"Load and select an AnkiDroid deck first.",Toast.LENGTH_LONG).show(); return;} try { store.beginReview(anki.totalReps(store.deckId())); anki.openReviewer(store.deckId()); } catch(Exception e){Toast.makeText(this,"Cannot open AnkiDroid. Check installation and permission.",Toast.LENGTH_LONG).show();} }
}
