package com.robby.noads;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.VpnService;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

public class MainActivity extends Activity {
    private static final int VPN_REQUEST = 1001;
    private TextView statusView;
    private TextView countView;
    private Button toggleButton;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable refresher = new Runnable() {
        @Override public void run() {
            refresh();
            handler.postDelayed(this, 2000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        int pad = dp(24);
        root.setPadding(pad, dp(40), pad, pad);

        TextView title = new TextView(this);
        title.setText("NoAds");
        title.setTextSize(40);
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("Blocks ads inside apps, phone-wide");
        subtitle.setTextSize(16);
        subtitle.setGravity(Gravity.CENTER);
        subtitle.setPadding(0, dp(4), 0, dp(28));
        root.addView(subtitle);

        statusView = new TextView(this);
        statusView.setTextSize(20);
        statusView.setGravity(Gravity.CENTER);
        root.addView(statusView);

        countView = new TextView(this);
        countView.setTextSize(16);
        countView.setGravity(Gravity.CENTER);
        countView.setPadding(0, dp(8), 0, dp(24));
        root.addView(countView);

        toggleButton = new Button(this);
        toggleButton.setTextSize(20);
        toggleButton.setPadding(dp(32), dp(16), dp(32), dp(16));
        toggleButton.setOnClickListener(v -> {
            if (AdBlockVpnService.isRunning()) {
                Intent stop = new Intent(this, AdBlockVpnService.class);
                stop.setAction(AdBlockVpnService.ACTION_STOP);
                startService(stop);
                handler.postDelayed(this::refresh, 400);
            } else {
                Intent prepare = VpnService.prepare(this);
                if (prepare != null) {
                    startActivityForResult(prepare, VPN_REQUEST);
                } else {
                    startVpn();
                }
            }
        });
        root.addView(toggleButton);

        TextView notes = new TextView(this);
        notes.setTextSize(14);
        notes.setPadding(0, dp(32), 0, 0);
        notes.setText(
            "How it works\n" +
            "NoAds uses Android's VPN slot, but only for DNS lookups (the phone book apps use to find ad servers). " +
            "Your normal traffic does not go through it and nothing is sent to a server of ours. " +
            "Lookups for known ad and tracking servers are blocked; everything else is forwarded to Cloudflare DNS (1.1.1.1).\n\n" +
            "Good to know\n" +
            "• Only one VPN can run at a time, so this replaces any other VPN while it is on.\n" +
            "• If ads still show, turn off Private DNS (Settings > Network > Private DNS > Off) and turn off Chrome's Secure DNS (Chrome > Settings > Privacy > Use secure DNS > Off). Those bypass the blocker.\n" +
            "• Ads built into YouTube, Facebook, and Instagram come from the same servers as their videos and posts, so no DNS blocker can remove those.\n" +
            "• If an app or login breaks, tap Stop, use the app, then start NoAds again.\n" +
            "• To keep it running, set battery for NoAds to Unrestricted in Settings > Apps > NoAds > Battery.");
        root.addView(notes);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        setContentView(scroll);
    }

    private void startVpn() {
        Intent start = new Intent(this, AdBlockVpnService.class);
        start.setAction(AdBlockVpnService.ACTION_START);
        startService(start);
        handler.postDelayed(this::refresh, 600);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == VPN_REQUEST && resultCode == RESULT_OK) {
            startVpn();
        }
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(refresher);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(refresher);
        super.onPause();
    }

    private void refresh() {
        boolean running = AdBlockVpnService.isRunning();
        statusView.setText(running ? "● Blocking ads" : "○ Off");
        statusView.setTextColor(running ? Color.rgb(46, 125, 50) : Color.GRAY);
        SharedPreferences prefs = getSharedPreferences(AdBlockVpnService.PREFS, MODE_PRIVATE);
        long blocked = prefs.getLong(AdBlockVpnService.KEY_BLOCKED, 0);
        int domains = prefs.getInt(AdBlockVpnService.KEY_DOMAINS, 0);
        countView.setText(blocked + " ad lookups blocked"
                + (domains > 0 ? "\n" + domains + " ad servers on the block list" : ""));
        toggleButton.setText(running ? "Stop" : "Start blocking");
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
