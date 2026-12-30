package com.aanotificationshade.app;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.util.Log;

import androidx.car.app.CarContext;
import androidx.car.app.media.CarAudioRecord;
import androidx.car.app.versioning.CarAppApiLevels;

import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;

/**
 * Listens for a spoken reply through the car's microphone and turns it into text with the
 * phone's speech recognition. Nothing is sent from here: the reply screen shows the words first.
 */
final class VoiceReply {

    interface Listener {
        void onPartial(String text);
        void onResult(String text);
        void onError(String message);
    }

    private static final String TAG = NotifListener.TAG;
    private static final long MAX_LISTEN_MS = 20_000;

    private final CarContext car;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private SpeechRecognizer recognizer;
    private CarAudioRecord record;
    private ParcelFileDescriptor[] pipe;
    private volatile boolean recording;
    private AudioFocusRequest focus;
    private boolean finished;

    VoiceReply(CarContext car, Listener listener) {
        this.car = car;
        this.listener = listener;
    }

    static boolean hasMicPermission(Context c) {
        return c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    void start() {
        Context app = car.getApplicationContext();
        if (!SpeechRecognizer.isRecognitionAvailable(app)) {
            fail("Speech recognition isn't available on your phone.");
            return;
        }
        AudioManager am = app.getSystemService(AudioManager.class);
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .build();
        if (am != null) am.requestAudioFocus(focus);

        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2000L)
                .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, app.getPackageName());

        // The car's microphone, through Android Auto. Older car software falls back to the phone's.
        boolean carMic = car.getCarAppApiLevel() >= CarAppApiLevels.LEVEL_5;
        if (carMic) {
            try {
                record = CarAudioRecord.create(car);
                pipe = ParcelFileDescriptor.createPipe();
                intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pipe[0])
                        .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                        .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                        .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE,
                                CarAudioRecord.AUDIO_CONTENT_SAMPLING_RATE);
            } catch (IOException | RuntimeException e) {
                Log.w(TAG, "car microphone unavailable, using the phone's", e);
                record = null;
                closePipe();
            }
        }

        recognizer = SpeechRecognizer.createSpeechRecognizer(app);
        recognizer.setRecognitionListener(new RecognitionListener() {
            @Override public void onReadyForSpeech(Bundle params) {}
            @Override public void onBeginningOfSpeech() {}
            @Override public void onRmsChanged(float rmsdB) {}
            @Override public void onBufferReceived(byte[] buffer) {}
            @Override public void onEndOfSpeech() { stopRecording(); }
            @Override public void onEvent(int eventType, Bundle params) {}

            @Override public void onPartialResults(Bundle partial) {
                String t = best(partial);
                if (t != null && !finished) listener.onPartial(t);
            }

            @Override public void onResults(Bundle results) {
                String t = best(results);
                if (t == null || t.trim().isEmpty()) fail("I didn't catch that.");
                else succeed(t.trim());
            }

            @Override public void onError(int error) {
                switch (error) {
                    case SpeechRecognizer.ERROR_NO_MATCH:
                    case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                        fail("I didn't catch that.");
                        break;
                    case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                        fail("Microphone permission is off. Turn it on in AA Notification Shade on your phone.");
                        break;
                    case SpeechRecognizer.ERROR_NETWORK:
                    case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
                    case SpeechRecognizer.ERROR_SERVER:
                        fail("Speech recognition needs a connection right now. Try again.");
                        break;
                    default:
                        fail("Voice reply didn't work (error " + error + ").");
                }
            }
        });
        try {
            recognizer.startListening(intent);
        } catch (RuntimeException e) {
            fail("Voice reply couldn't start.");
            return;
        }
        if (record != null) startPump();
        main.postDelayed(this::stopRecording, MAX_LISTEN_MS);
    }

    /** Copies the car microphone's sound into the recognizer. */
    private void startPump() {
        final CarAudioRecord rec = record;
        final ParcelFileDescriptor writeEnd = pipe[1];
        recording = true;
        try {
            rec.startRecording();
        } catch (RuntimeException e) {
            Log.w(TAG, "car microphone failed", e);
            recording = false;
            fail("The car's microphone isn't available.");
            return;
        }
        new Thread(() -> {
            byte[] buf = new byte[CarAudioRecord.AUDIO_CONTENT_BUFFER_SIZE];
            try (OutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(writeEnd)) {
                while (recording) {
                    int n = rec.read(buf, 0, buf.length);
                    if (n < 0) break;
                    if (n > 0) out.write(buf, 0, n);
                }
            } catch (IOException | RuntimeException e) {
                Log.w(TAG, "microphone stream ended", e);
            }
            try {
                rec.stopRecording();
            } catch (RuntimeException ignored) {
            }
        }, "aa-shade-mic").start();
    }

    private void stopRecording() {
        recording = false;
        if (recognizer != null && !finished) {
            try {
                recognizer.stopListening();
            } catch (RuntimeException ignored) {
            }
        }
    }

    void cancel() {
        if (finished) return;
        finished = true;
        cleanup();
    }

    private void succeed(String text) {
        if (finished) return;
        finished = true;
        cleanup();
        listener.onResult(text);
    }

    private void fail(String msg) {
        if (finished) return;
        finished = true;
        cleanup();
        listener.onError(msg);
    }

    private void cleanup() {
        main.removeCallbacksAndMessages(null);
        recording = false;
        if (recognizer != null) {
            try {
                recognizer.cancel();
                recognizer.destroy();
            } catch (RuntimeException ignored) {
            }
            recognizer = null;
        }
        if (pipe != null) {
            try {
                pipe[0].close();
            } catch (IOException ignored) {
            }
        }
        pipe = null;
        AudioManager am = car.getApplicationContext().getSystemService(AudioManager.class);
        if (am != null && focus != null) am.abandonAudioFocusRequest(focus);
        focus = null;
    }

    private void closePipe() {
        if (pipe == null) return;
        for (ParcelFileDescriptor p : pipe) {
            try {
                p.close();
            } catch (IOException ignored) {
            }
        }
        pipe = null;
    }

    private static String best(Bundle b) {
        if (b == null) return null;
        ArrayList<String> list = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        return list == null || list.isEmpty() ? null : list.get(0);
    }
}
