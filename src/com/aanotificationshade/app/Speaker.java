package com.aanotificationshade.app;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import java.util.Locale;

/**
 * "Read aloud": speaks a notification through the phone's text-to-speech voice. Android Auto
 * plays it through the car speakers, and music lowers its volume while it talks.
 */
final class Speaker {

    interface Listener { void onSpeakingChanged(String key); }

    private static Speaker sInstance;

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private TextToSpeech tts;
    private boolean ready;
    private String pendingKey, pendingText;
    private String speakingKey;
    private Listener listener;
    private AudioFocusRequest focus;

    private static final AudioAttributes ATTRS = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build();

    static synchronized Speaker get(Context c) {
        if (sInstance == null) sInstance = new Speaker(c.getApplicationContext());
        return sInstance;
    }

    private Speaker(Context app) { this.app = app; }

    void setListener(Listener l) { listener = l; }

    String speakingKey() { return speakingKey; }

    void speak(String key, String text) {
        stop();
        if (tts == null) {
            pendingKey = key;
            pendingText = text;
            tts = new TextToSpeech(app, status -> main.post(() -> {
                ready = status == TextToSpeech.SUCCESS;
                if (ready) {
                    tts.setAudioAttributes(ATTRS);
                    tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                        @Override public void onStart(String id) {}
                        @Override public void onDone(String id) { main.post(() -> finished(id)); }
                        @Override public void onError(String id) { main.post(() -> finished(id)); }
                        @Override public void onStop(String id, boolean interrupted) { main.post(() -> finished(id)); }
                    });
                    if (pendingText != null) speakNow(pendingKey, pendingText);
                } else {
                    pendingText = null;
                    pendingKey = null;
                }
            }));
            return;
        }
        if (!ready) {
            pendingKey = key;
            pendingText = text;
            return;
        }
        speakNow(key, text);
    }

    private void speakNow(String key, String text) {
        pendingKey = null;
        pendingText = null;
        AudioManager am = app.getSystemService(AudioManager.class);
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(ATTRS).build();
        if (am != null) am.requestAudioFocus(focus);
        try {
            tts.setLanguage(Locale.getDefault());
        } catch (RuntimeException ignored) {
        }
        speakingKey = key;
        if (listener != null) listener.onSpeakingChanged(key);
        // Long texts are split, because the voice engine refuses very long utterances.
        int max = Math.max(200, TextToSpeech.getMaxSpeechInputLength() - 10);
        int start = 0, part = 0;
        while (start < text.length()) {
            int end = Math.min(text.length(), start + max);
            if (end < text.length()) {
                int cut = text.lastIndexOf(' ', end);
                if (cut > start + max / 2) end = cut;
            }
            tts.speak(text.substring(start, end), part == 0 ? TextToSpeech.QUEUE_FLUSH : TextToSpeech.QUEUE_ADD,
                    new Bundle(), key + "#" + part);
            start = end;
            part++;
        }
        lastPart = key + "#" + (part - 1);
    }

    private String lastPart;

    private void finished(String id) {
        if (id == null || !id.equals(lastPart)) return;
        done();
    }

    private void done() {
        AudioManager am = app.getSystemService(AudioManager.class);
        if (am != null && focus != null) am.abandonAudioFocusRequest(focus);
        focus = null;
        if (speakingKey != null) {
            speakingKey = null;
            if (listener != null) listener.onSpeakingChanged(null);
        }
    }

    void stop() {
        pendingText = null;
        pendingKey = null;
        if (tts != null && ready) tts.stop();
        lastPart = null;
        done();
    }

    void shutdown() {
        stop();
        if (tts != null) tts.shutdown();
        tts = null;
        ready = false;
    }
}
