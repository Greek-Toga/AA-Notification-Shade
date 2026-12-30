package com.aanotificationshade.app;

import android.Manifest;
import android.app.ActivityOptions;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.car.app.CarContext;
import androidx.car.app.CarToast;
import androidx.car.app.Screen;
import androidx.car.app.model.Action;
import androidx.car.app.model.CarColor;
import androidx.car.app.model.Header;
import androidx.car.app.model.MessageTemplate;
import androidx.car.app.model.Template;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;

import java.util.Collections;

/**
 * "Reply by voice": listens, shows (and reads out) what it heard, and sends it only after you
 * tap Send. The reply goes through the chat app's own Reply button, the same way the widget's
 * typed replies do.
 */
final class VoiceScreen extends Screen implements DefaultLifecycleObserver {

    private static final int LISTENING = 0, CONFIRM = 1, ERROR = 2, PERMISSION = 3;

    private final String key;
    private String who = "";
    private int state = LISTENING;
    private String heard = "";
    private String error = "";
    private VoiceReply voice;
    private long lastRefresh;

    VoiceScreen(@NonNull CarContext car, String key) {
        super(car);
        this.key = key;
        StatusBarNotification sbn = NotifListener.findActive(key);
        if (sbn != null) {
            NotifContent.Content c = NotifContent.content(sbn, null);
            if (c.title != null) who = c.title.toString();
        }
        getLifecycle().addObserver(this);
    }

    @Override
    public void onStart(@NonNull LifecycleOwner owner) {
        if (state == LISTENING && voice == null) begin();
    }

    @Override
    public void onStop(@NonNull LifecycleOwner owner) {
        if (voice != null) voice.cancel();
        voice = null;
    }

    private void begin() {
        if (!VoiceReply.hasMicPermission(getCarContext())) {
            state = PERMISSION;
            invalidate();
            // Shows Android's permission prompt on the phone.
            try {
                getCarContext().requestPermissions(Collections.singletonList(Manifest.permission.RECORD_AUDIO),
                        (granted, rejected) -> {
                            if (!granted.isEmpty()) listen();
                            else showError("Voice replies need the microphone. Allow it in AA Notification Shade on your phone.");
                        });
            } catch (RuntimeException e) {
                showError("Voice replies need the microphone. Allow it in AA Notification Shade on your phone.");
            }
            return;
        }
        listen();
    }

    private void listen() {
        state = LISTENING;
        heard = "";
        invalidate();
        Speaker.get(getCarContext()).stop();
        voice = new VoiceReply(getCarContext(), new VoiceReply.Listener() {
            @Override public void onPartial(String text) {
                heard = text;
                // Don't redraw on every word: Android Auto limits how often a screen may change.
                long now = SystemClock.uptimeMillis();
                if (now - lastRefresh > 1200) {
                    lastRefresh = now;
                    invalidate();
                }
            }

            @Override public void onResult(String text) {
                voice = null;
                heard = text;
                state = CONFIRM;
                invalidate();
                Speaker.get(getCarContext()).speak("confirm:" + key, "Your reply: " + text + ". Send it?");
            }

            @Override public void onError(String message) {
                voice = null;
                showError(message);
            }
        });
        voice.start();
    }

    private void showError(String message) {
        error = message;
        state = ERROR;
        invalidate();
    }

    @NonNull
    @Override
    public Template onGetTemplate() {
        String title = who.isEmpty() ? "Reply" : "Reply to " + who;
        Header header = new Header.Builder().setTitle(title).setStartHeaderAction(Action.BACK).build();
        MessageTemplate.Builder b;
        switch (state) {
            case CONFIRM:
                b = new MessageTemplate.Builder("“" + heard + "”");
                b.addAction(new Action.Builder().setTitle("Send")
                        .setBackgroundColor(CarColor.PRIMARY)
                        .setFlags(Action.FLAG_PRIMARY)
                        .setOnClickListener(this::send).build());
                b.addAction(new Action.Builder().setTitle("Try again").setOnClickListener(this::listen).build());
                break;
            case ERROR:
                b = new MessageTemplate.Builder(error);
                b.addAction(new Action.Builder().setTitle("Try again").setOnClickListener(this::begin).build());
                break;
            case PERMISSION:
                b = new MessageTemplate.Builder("Check your phone to allow the microphone.");
                break;
            default:
                b = new MessageTemplate.Builder(heard.isEmpty() ? "Listening… say your reply." : "“" + heard + "”");
                b.addAction(new Action.Builder().setTitle("Cancel").setOnClickListener(() -> {
                    if (voice != null) voice.cancel();
                    voice = null;
                    getScreenManager().pop();
                }).build());
        }
        return b.setHeader(header).build();
    }

    private void send() {
        Speaker.get(getCarContext()).stop();
        String text = heard.trim();
        StatusBarNotification sbn = NotifListener.findActive(key);
        NotifActions.Act act = null;
        if (sbn != null) {
            for (NotifActions.Act a : NotifActions.list(sbn.getNotification())) {
                if (a.reply != null) { act = a; break; }
            }
        }
        if (act == null || text.isEmpty()) {
            CarToast.makeText(getCarContext(), "Couldn't send: that message is gone", CarToast.LENGTH_LONG).show();
            getScreenManager().pop();
            return;
        }
        try {
            Intent fill = new Intent().addFlags(Intent.FLAG_RECEIVER_FOREGROUND);
            Bundle results = new Bundle();
            results.putCharSequence(act.reply.getResultKey(), text);
            RemoteInput.addResultsToIntent(act.inputs, fill, results);
            RemoteInput.setResultsSource(fill, RemoteInput.SOURCE_FREE_FORM_INPUT);
            ActivityOptions opts = ActivityOptions.makeBasic();
            opts.setPendingIntentBackgroundActivityStartMode(android.os.Build.VERSION.SDK_INT >= 36
                    ? ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS
                    : ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
            act.intent.send(getCarContext(), 0, fill, null, null, null, opts.toBundle());
            CarToast.makeText(getCarContext(), "Reply sent", CarToast.LENGTH_SHORT).show();
        } catch (PendingIntent.CanceledException | RuntimeException e) {
            Log.w(NotifListener.TAG, "reply failed", e);
            CarToast.makeText(getCarContext(), "Couldn't send the reply", CarToast.LENGTH_LONG).show();
        }
        NotifListener.changed(false);
        getScreenManager().pop();
    }
}
