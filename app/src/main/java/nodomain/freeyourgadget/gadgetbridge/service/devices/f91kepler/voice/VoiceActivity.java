package nodomain.freeyourgadget.gadgetbridge.service.devices.f91kepler.voice;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.telephony.SubscriptionManager;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.*;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.function.Consumer;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import static nodomain.freeyourgadget.gadgetbridge.service.devices.f91kepler.voice.VoicePolicy.*;

/** The conversation is the landing page. No activity is involved in command execution. */
public final class VoiceActivity extends Activity {
    private static final int PAPER = 0xff141619, INK = 0xfffaf8f3, MUTED = 0xffb3bac1, GOLD = 0xffffc15a;
    private VoiceStore store;
    private GBDevice device;
    private LinearLayout body;
    private boolean settings;
    private final Runnable update = () -> runOnUiThread(this::render);

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        device = getIntent().getParcelableExtra(GBDevice.EXTRA_DEVICE);
        if (device == null) { finish(); return; }
        store = VoiceStore.get(device.getAddress());
        if (!store.visible(false)) { finish(); return; }
        store.listeners.add(update);
        render();
    }

    @Override public void onBackPressed() {
        if (settings) { settings = false; render(); } else super.onBackPressed();
    }

    @Override protected void onDestroy() {
        if (store != null) {
            store.listeners.remove(update);
            if (isFinishing()) store.clearTemporary();
        }
        super.onDestroy();
    }

    private int dp(int size) { return Math.round(size * getResources().getDisplayMetrics().density); }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(16),dp(10),dp(16),dp(12));
        return layout;
    }

    private TextView text(String value, int size, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setPadding(dp(6),dp(7),dp(6),dp(7));
        return view;
    }

    private void label(String title) {
        TextView label = text(title,14,GOLD);
        label.setTypeface(Typeface.DEFAULT_BOLD);
        label.setPadding(dp(6),dp(24),dp(6),dp(6));
        body.addView(label);
    }

    private void action(String title, Runnable run) {
        TextView view = text(title,17,INK);
        view.setMinHeight(dp(48));
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setOnClickListener(v -> run.run());
        body.addView(view);
    }

    private void toggle(String title, boolean value, Consumer<Boolean> change) {
        Switch toggle = new Switch(this);
        toggle.setText(title);
        toggle.setTextSize(16);
        toggle.setChecked(value);
        toggle.setMinHeight(dp(50));
        toggle.setPadding(dp(6),0,dp(6),0);
        toggle.setOnCheckedChangeListener((v,on) -> change.accept(on));
        body.addView(toggle);
    }

    private void render() {
        if (isFinishing() || isDestroyed()) return;
        VoiceStore.State s;
        try { s = store.snapshot(); }
        catch (Blocked e) {
            new AlertDialog.Builder(this).setTitle("Private storage unavailable")
                    .setMessage("Reset Voice on this phone? This clears conversations, contacts and settings.")
                    .setNegativeButton("Cancel",(d,i) -> finish()).setOnCancelListener(d -> finish())
                    .setPositiveButton("Reset Voice",(d,i) -> {
                        VoiceStore.forget(device.getAddress());
                        send("disable");
                        finish();
                    }).show();
            return;
        }
        LinearLayout page = column();
        page.setOnApplyWindowInsetsListener((view,insets) -> {
            view.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());
            return insets;
        });
        page.setBackgroundColor(PAPER);
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(16),dp(8),dp(16),dp(8));
        TextView title = text(settings ? "Voice settings" : "Voice",24,INK);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        bar.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        bar.addView(text(!s.enabled ? "OFF" : s.trial ? "TRIAL" : "LIVE",14,GOLD));
        TextView gear = text(settings ? "Done" : "⚙",settings ? 16 : 26,INK);
        gear.setMinWidth(dp(52));
        gear.setMinHeight(dp(48));
        gear.setGravity(Gravity.CENTER);
        gear.setContentDescription(settings ? "Back to Voice" : "Voice settings");
        gear.setOnClickListener(v -> { settings = !settings; render(); });
        bar.addView(gear);
        page.addView(bar);
        ScrollView scroll = new ScrollView(this);
        body = column();
        scroll.addView(body);
        page.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        body.addView(text(store.status,14,MUTED));
        if (settings) preferences(s); else conversation(s);
        int y = settings && previousSettings && previous != null ? previous.getScrollY() : 0;
        previousSettings = settings;
        previous = scroll;
        setContentView(page);
        scroll.post(() -> {
            if (settings) scroll.scrollTo(0,y);
            else scroll.fullScroll(View.FOCUS_DOWN);
        });
    }

    private boolean previousSettings;
    private ScrollView previous;

    private void conversation(VoiceStore.State s) {
        if (s.history.isEmpty()) {
            label("From the watch clock");
            body.addView(text("Press the right button for two seconds. Let go, wait for REC and speak. Pause briefly after your last word, then press again to stop.",19,INK));
            body.addView(text("Try “Where is my phone?” or “Play music”. Your words and the result appear here.",16,MUTED));
            action("Voice settings   ›",() -> { settings = true; render(); });
        }
        for (VoiceStore.Entry entry : s.history) {
            String time = DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT).format(new Date(entry.time));
            TextView when = text(time + "  ·  " + entry.language,12,MUTED);
            when.setGravity(Gravity.END);
            body.addView(when);
            bubble(entry.speech.isEmpty() ? "No clear speech" : entry.speech,true,entry.id);
            bubble((entry.understood.isEmpty() ? "No match" : entry.understood) + "\n\n"
                    + (entry.trial ? "Trial" : "Live") + " · " + entry.result + "\n" + entry.route,false,entry.id);
        }
        if (!s.history.isEmpty()) body.addView(text("Hold a message to delete the exchange",12,MUTED));
    }

    private void bubble(String value, boolean mine, String id) {
        TextView view = text(value,16,mine ? PAPER : INK);
        view.setPadding(dp(15),dp(11),dp(15),dp(11));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(mine ? GOLD : 0xff292e34);
        bg.setCornerRadius(dp(18));
        view.setBackground(bg);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2,-2);
        params.gravity = mine ? Gravity.END : Gravity.START;
        params.setMargins(mine ? dp(34) : 0,dp(3),mine ? 0 : dp(34),dp(7));
        view.setOnLongClickListener(v -> { confirmDelete(id); return true; });
        body.addView(view,params);
    }

    private void confirmDelete(String id) {
        new AlertDialog.Builder(this).setTitle(id == null ? "Clear conversations?" : "Delete this exchange?")
                .setMessage("This cannot undo a sent message.").setNegativeButton("Cancel",null)
                .setPositiveButton("Delete",(d,i) -> store.delete(id)).show();
    }

    private void send(String operation) {
        GBApplication.deviceService(device).onSendConfiguration("f91_voice_" + operation);
    }

    private void preferences(VoiceStore.State s) {
        toggle("Voice button",s.enabled,on -> {
            if (!on) store.configure(c -> { c.enabled = false; c.trial = true; });
            if (store.supported) send(on ? "enable" : "disable");
            else message(on ? "Connect the watch to enable Voice" : "Voice will turn off on the watch when it reconnects");
            render();
        });
        body.addView(text("Open Voice pairing in watch Settings before enabling. Compare the numbers during pairing. For an older pairing, forget the watch and pair again.",14,MUTED));
        if (s.enabled) toggle("Trial mode",s.trial,on -> {
            if (!on && !store.supported) { message("Connect the watch to turn Trial off"); render(); }
            else store.configure(c -> c.trial = on);
        });
        body.addView(text(s.trial ? "Shows what would happen. No phone action runs." :
                "Allowed actions run immediately. A misheard message can be sent.",14,GOLD));
        label("Interpretation");
        action("Speech on this phone  ·  " + (s.german ? "German" : "English"),() ->
                choose("Language",List.of("English","German"),lang -> {
                    store.configure(c -> c.german = lang.equals("German"));
                    if (store.supported) send("language");
                }));
        action("After saved phrases  ·  " + s.route,() -> choose("Interpretation",VoiceProvider.routes(this),route -> {
            if ("Offline".equals(route)) store.configure(c -> c.route = route);
            else new AlertDialog.Builder(this).setTitle(route)
                    .setMessage("Unmatched words, possibly including names, go to your computer and this provider. Trial can also use quota. API routes cost money. No automatic fallback.")
                    .setNegativeButton("Cancel",null).setPositiveButton("Use this route",(d,i) -> store.configure(c -> c.route = route)).show();
        }));
        body.addView(text("Offline needs no account. Install and pair Voice Helper for optional services. While locked only ring, basic music and battery work.",14,MUTED));
        label("My phrases");
        for (var item : s.phrases().entrySet()) action(item.getKey() + "  ·  " + item.getValue().label,
                () -> phrase(s,item.getKey()));
        action("+ Add phrase",() -> phrase(s,""));
        action("Test a phrase without running it",() -> input("Preview","",value -> {
            List<Plan> plans = match(value,1,s.german,s.phrases(),s.contacts);
            message(plans == null ? "No phrase" : describe(plans));
        }));
        label("Allowed actions");
        for (Action a : Action.values()) toggle(a.label,s.allowed.contains(a),on -> {
            store.configure(c -> { if (on) c.allowed.add(a); else c.allowed.remove(a); });
            if (on && a == Action.SMS) requestPermissions(new String[]{Manifest.permission.SEND_SMS,Manifest.permission.READ_PHONE_STATE},1);
            if (on && (a == Action.TORCH || a == Action.DARK)) requestPermissions(new String[]{Manifest.permission.CAMERA},2);
        });
        body.addView(text("Volume is capped at 60%. Timers can be delayed by Android. Ring needs companion pairing.",14,MUTED));
        if (s.allowed.contains(Action.SMS)) {
            label("Direct SMS · English");
            body.addView(text("Carrier fees can apply. Use ordinary mobile numbers only. Say “Text Mia I’m on my way”. Up to three parts.",14,MUTED));
            action("Select SIM  ·  " + (s.sim < 0 ? "None" : "ID " + s.sim),this::sim);
            s.contacts.forEach((name,number) -> action(name + "   " + number + "   ·   Remove",() -> store.configure(c -> c.contacts.remove(name))));
            action("+ Allow contact",() -> input("One spoken name","",name -> {
                String alias = key(name);
                if (!alias.matches("[a-z]{2,24}") || s.contacts.containsKey(alias)) throw new Blocked("Choose a unique name");
                input("Mobile number with country code","+",number -> {
                    if (!number.matches("\\+[1-9][0-9]{9,14}") || s.contacts.containsValue(number)) throw new Blocked("Check the number");
                    store.configure(c -> c.contacts.put(alias,number));
                });
            }));
        }
        label("Conversations");
        action("Keep  ·  " + (s.days == 0 ? "This session" : s.days + " days"),() ->
                choose("Keep conversations",List.of("This session","7 days","30 days"),value ->
                        store.configure(c -> c.days = value.startsWith("7") ? 7 : value.startsWith("30") ? 30 : 0)));
        action("Clear all conversations",() -> confirmDelete(null));
        if (!s.notes.isEmpty()) {
            label("Private notes and to-dos");
            for (String note : s.notes) action(note + "   ·   Remove",() -> store.configure(c -> c.notes.remove(note)));
        }
    }

    private void sim() {
        if (checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.SEND_SMS,Manifest.permission.READ_PHONE_STATE},1);
            return;
        }
        var sims = getSystemService(SubscriptionManager.class).getActiveSubscriptionInfoList();
        if (sims == null || sims.isEmpty()) { message("No active SIM"); return; }
        List<String> names = new ArrayList<>();
        for (var sim : sims) names.add("SIM " + (sim.getSimSlotIndex()+1) + " · " + sim.getDisplayName());
        choose("SIM",names,name -> store.configure(c -> c.sim = sims.get(names.indexOf(name)).getSubscriptionId()));
    }

    private void phrase(VoiceStore.State s, String old) {
        List<String> choices = new ArrayList<>();
        for (Action a : Action.values()) if (a.fixed()) choices.add(a.label);
        if (!old.isEmpty()) choices.add("Delete");
        choose("Action",choices,value -> {
            if ("Delete".equals(value)) { store.configure(c -> c.phrases().remove(old)); return; }
            input("When I say",old,words -> {
                validateAlias(words,s.german);
                String k = key(words);
                if (!old.equals(k) && s.phrases().containsKey(k)) throw new Blocked("Phrase already exists");
                store.configure(c -> {
                    c.phrases().remove(old);
                    c.phrases().put(k,Action.values()[choices.indexOf(value)]);
                });
            });
        });
    }

    private void choose(String title, List<String> items, Consumer<String> choice) {
        new AlertDialog.Builder(this).setTitle(title).setItems(items.toArray(new String[0]),
                (dialog,i) -> choice.accept(items.get(i))).show();
    }

    private void input(String title, String value, Consumer<String> save) {
        EditText field = new EditText(this);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        field.setText(value);
        field.setSelection(value.length());
        new AlertDialog.Builder(this).setTitle(title).setView(field).setNegativeButton("Cancel",null)
                .setPositiveButton("OK",(d,i) -> {
                    try { save.accept(field.getText().toString().trim()); }
                    catch (Blocked e) { message(e.getMessage()); }
                }).show();
    }

    private void message(String value) { Toast.makeText(this,value,Toast.LENGTH_LONG).show(); }
}
