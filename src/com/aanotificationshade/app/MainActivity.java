package com.aanotificationshade.app;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Button;
import android.widget.Switch;
import android.widget.TextView;

/** Phone setup screen: notification access, microphone, which apps show, and the delete buttons. */
public class MainActivity extends Activity {

    private static final int REQ_MIC = 7;
    private static final int REQ_NOTIF = 8;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        CarLog.init(this);

        ((Button) findViewById(R.id.btn_access)).setOnClickListener(v -> openAccessSettings());
        ((Button) findViewById(R.id.btn_appinfo)).setOnClickListener(v -> openAppInfo());
        ((Button) findViewById(R.id.btn_mic)).setOnClickListener(v -> {
            if (VoiceReply.hasMicPermission(this)) return;
            if (shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)
                    || !Prefs.file(this).getBoolean("mic_asked", false)) {
                Prefs.file(this).edit().putBoolean("mic_asked", true).apply();
                requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            } else {
                // Android won't ask again after two refusals; the switch is in App info instead.
                openAppInfo();
            }
        });
        ((Button) findViewById(R.id.btn_apps)).setOnClickListener(v ->
                startActivity(new Intent(this, AppsActivity.class)));

        Switch popups = findViewById(R.id.switch_popups);
        popups.setChecked(Prefs.carPopups(this));
        popups.setOnCheckedChangeListener((b, on) -> {
            Prefs.setCarPopups(this, on);
            if (!on) CarPopups.clearAll(this);
        });
        ((Button) findViewById(R.id.btn_notif_perm)).setOnClickListener(v -> {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return;
            if (shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
                    || !Prefs.file(this).getBoolean("notif_asked", false)) {
                Prefs.file(this).edit().putBoolean("notif_asked", true).apply();
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
            } else {
                startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
            }
        });

        Switch dismiss = findViewById(R.id.switch_dismiss);
        dismiss.setChecked(Prefs.dismissEnabled(this));
        dismiss.setOnCheckedChangeListener((b, on) -> {
            Prefs.setDismissEnabled(this, on);
            NotifListener.changed(true);
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        boolean granted = NotifListener.hasAccess(this);
        ((TextView) findViewById(R.id.status)).setText(granted
                ? "✓ Notification access is on"
                : "Notification access is off");
        if (granted) NotifListener.ensureConnected(this);
        boolean mic = VoiceReply.hasMicPermission(this);
        ((TextView) findViewById(R.id.mic_status)).setText(mic
                ? "✓ Microphone allowed"
                : "Microphone not allowed yet");
        findViewById(R.id.btn_mic).setEnabled(!mic);
        boolean notif = checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
        ((TextView) findViewById(R.id.notif_status)).setText(notif
                ? "✓ Notifications allowed"
                : "Notifications not allowed yet: car pop-ups won't show");
        findViewById(R.id.btn_notif_perm).setEnabled(!notif);
        int hiddenApps = Prefs.hiddenApps(this).size();
        ((TextView) findViewById(R.id.apps_status)).setText(hiddenApps == 0
                ? "No apps are hidden from the car."
                : hiddenApps == 1 ? "1 app is hidden from the car."
                : hiddenApps + " apps are hidden from the car.");
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        onResume();
    }

    private void openAppInfo() {
        startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", getPackageName(), null)));
    }

    private void openAccessSettings() {
        ComponentName cn = new ComponentName(this, NotifListener.class);
        Intent detail = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, cn.flattenToString());
        try {
            startActivity(detail);
        } catch (ActivityNotFoundException e) {
            startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
        }
    }
}
