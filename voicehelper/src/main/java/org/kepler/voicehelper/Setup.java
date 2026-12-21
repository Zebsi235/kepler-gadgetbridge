package org.kepler.voicehelper;

import android.app.Activity;
import android.os.Bundle;
import android.view.WindowManager;
import android.widget.*;
import android.text.InputType;

public final class Setup extends Activity {
    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(24 * getResources().getDisplayMetrics().density);
        page.setOnApplyWindowInsetsListener((view,insets) -> {
            view.setPadding(pad + insets.getSystemWindowInsetLeft(),pad + insets.getSystemWindowInsetTop(),
                    pad + insets.getSystemWindowInsetRight(),pad + insets.getSystemWindowInsetBottom());
            return insets;
        });
        TextView header = new TextView(this);
        header.setTextSize(25);
        header.setText("Pair your computer");
        page.addView(header);
        TextView status = new TextView(this);
        status.setTextSize(17);
        status.setPadding(0,pad,0,pad);
        status.setText(Plans.prefs(this).contains("pin") ? "Paired · " + Plans.prefs(this).getString("routes","") :
                "Paste the one-time line from your own relay. Only unmatched text goes to the service you select in Voice.");
        page.addView(status);
        EditText code = new EditText(this);
        code.setSaveEnabled(false);
        code.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        code.setHint("Pairing line");
        page.addView(code);
        Button pair = new Button(this);
        pair.setText("Pair");
        page.addView(pair);
        Button disconnect = new Button(this);
        disconnect.setText("Disconnect");
        page.addView(disconnect);
        disconnect.setOnClickListener(v -> {
            try {
                Plans.keys().deleteEntry(Plans.KEY);
                Plans.prefs(this).edit().clear().commit();
                status.setText("Disconnected. Revoke this phone on the computer too.");
            } catch (Exception e) { status.setText("Could not remove pairing"); }
        });
        pair.setOnClickListener(v -> {
            String input = code.getText().toString().trim();
            code.setText("");
            pair.setEnabled(false);
            disconnect.setEnabled(false);
            new Thread(() -> {
                try {
                    Plans.pair(this,input);
                    runOnUiThread(() -> status.setText("Paired · " + Plans.prefs(this).getString("routes","")));
                } catch (Exception e) {
                    runOnUiThread(() -> status.setText("Pairing failed. Check the network and use a fresh code."));
                } finally {
                    runOnUiThread(() -> { pair.setEnabled(true); disconnect.setEnabled(true); });
                }
            }).start();
        });
        setContentView(page);
    }
}
