package com.aanotificationshade.app;

import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.service.notification.NotificationListenerService.RankingMap;
import android.service.notification.StatusBarNotification;
import android.view.Choreographer;
import android.view.Surface;
import android.widget.OverScroller;

import androidx.annotation.NonNull;
import androidx.car.app.AppManager;
import androidx.car.app.CarContext;
import androidx.car.app.CarToast;
import androidx.car.app.Screen;
import androidx.car.app.SurfaceCallback;
import androidx.car.app.SurfaceContainer;
import androidx.car.app.model.Action;
import androidx.car.app.model.ActionStrip;
import androidx.car.app.model.CarIcon;
import androidx.car.app.model.Template;
import androidx.car.app.navigation.model.NavigationTemplate;
import androidx.core.graphics.drawable.IconCompat;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;

/**
 * The car screen. Android Auto shows its own small button strip (used with a dial: up, down,
 * open, more); everything else is drawn by ShadeView on the screen area Android Auto gives a
 * navigation app for its map.
 *
 * Two threads, so Android Auto always gets an answer:
 * - the main thread only talks to Android Auto (templates, toasts, other screens) and never draws;
 * - the "render" thread owns ShadeView: reading notifications, laying out cards, loading
 *   pictures and drawing. If drawing ever stalls, Android Auto still gets its answers.
 */
final class ShadeScreen extends Screen implements SurfaceCallback, NotifListener.Watcher,
        Speaker.Listener, DefaultLifecycleObserver {

    private static final long TICK_MS = 60_000; // keeps "5m"-style times fresh

    private final Handler main = new Handler(Looper.getMainLooper());
    private final HandlerThread renderThread;
    private final Handler render;

    // ---- owned by the render thread ----
    private final ShadeView view;
    private OverScroller scroller;
    private Choreographer choreographer;
    private SurfaceContainer surface;
    private Rect visible;
    private boolean framePending;
    private boolean firstFrameDone;
    private boolean laidOut;
    private boolean surfaceProblemNoted;
    private boolean softwareOnly;
    /** Where scrolling is heading. Each frame moves part of the way there, so drags look smooth. */
    private float target;

    // ---- copied from the render thread for the main thread's dial "More" button ----
    private volatile String focusNotifKey, focusGroupKey;

    private final Choreographer.FrameCallback frame = new Choreographer.FrameCallback() {
        @Override public void doFrame(long frameTimeNanos) {
            framePending = false;
            if (scroller.computeScrollOffset()) {
                view.scrollTo(scroller.getCurrY());
                target = view.scrollY();
                if (!scroller.isFinished()) requestFrame();
            } else {
                float max = view.maxScroll();
                if (target > max) target = max;
                if (target < 0) target = 0;
                float cur = view.scrollY();
                float gap = target - cur;
                if (Math.abs(gap) > 0.5f) {
                    // Ease toward the finger: about 40% of the way each frame (60 frames a second).
                    view.scrollTo(Math.abs(gap) < 1.5f ? target : cur + gap * 0.4f);
                    requestFrame();
                }
            }
            drawNow();
        }
    };

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            relayout();
            render.postDelayed(this, TICK_MS);
        }
    };

    ShadeScreen(@NonNull CarContext car) {
        super(car);
        CarLog.init(car);
        CarLog.step("Car screen: creating (car API level " + safeApiLevel(car) + ", "
                + (car.isDarkMode() ? "night" : "day") + ")");
        renderThread = new HandlerThread("aa-shade-render", Process.THREAD_PRIORITY_DISPLAY);
        renderThread.start();
        render = new Handler(renderThread.getLooper());
        view = new ShadeView(car, car.isDarkMode());
        render.post(() -> {
            scroller = new OverScroller(car);
            choreographer = Choreographer.getInstance();   // the render thread's own frame clock
        });
        car.getCarService(AppManager.class).setSurfaceCallback(this);
        CarLog.step("Car screen: asked Android Auto for the drawing surface");
        getLifecycle().addObserver(this);
    }

    private static int safeApiLevel(CarContext car) {
        try {
            return car.getCarAppApiLevel();
        } catch (RuntimeException e) {
            return -1;
        }
    }

    // ---------------------------------------------------------------- lifecycle (main thread)

    @Override
    public void onCreate(@NonNull LifecycleOwner owner) {
        NotifListener.watch(this);
        Speaker.get(getCarContext()).setListener(this);
        NotifListener.ensureConnected(getCarContext());
        render.postDelayed(tick, TICK_MS);
    }

    /** The car screen currently open, so phone settings can update it. */
    static volatile ShadeScreen sCurrent;

    @Override
    public void onStart(@NonNull LifecycleOwner owner) {
        CarLog.step("Car screen: on screen");
        sCurrent = this;
        CarPopups.setScreenVisible(getCarContext(), true);
        relayout();
    }

    @Override
    public void onStop(@NonNull LifecycleOwner owner) {
        CarPopups.setScreenVisible(getCarContext(), false);
    }

    @Override
    public void onDestroy(@NonNull LifecycleOwner owner) {
        CarLog.step("Car screen: closed");
        if (sCurrent == this) sCurrent = null;
        CarPopups.setScreenVisible(getCarContext(), false);
        NotifListener.unwatch(this);
        Speaker.get(getCarContext()).setListener(null);
        Speaker.get(getCarContext()).shutdown();
        render.removeCallbacksAndMessages(null);
        renderThread.quitSafely();
    }

    void onCarConfigurationChanged() {
        final boolean dark = getCarContext().isDarkMode();
        render.post(() -> {
            if (dark != view.isDark()) {
                CarLog.step("Car switched to " + (dark ? "night" : "day") + " mode");
                view.setDark(dark);
                relayoutNow();
            }
        });
    }

    @Override
    public void onShadeChanged() { relayout(); }

    @Override
    public void onSpeakingChanged(final String key) {
        render.post(() -> {
            view.speakingKey = key;
            requestFrame();
        });
    }

    // ---------------------------------------------------------------- template (main thread)

    private int templateCount;

    @NonNull
    @Override
    public Template onGetTemplate() {
        long t = SystemClock.uptimeMillis();
        ActionStrip strip = new ActionStrip.Builder()
                .addAction(stripAction(R.drawable.ic_arrow_up, () -> dial(-1)))
                .addAction(stripAction(R.drawable.ic_arrow_down, () -> dial(1)))
                .addAction(stripAction(R.drawable.ic_more_vert, this::dialMore))
                .build();
        Template tpl = new NavigationTemplate.Builder().setActionStrip(strip).build();
        if (templateCount++ < 3) {
            CarLog.step("Car screen: gave Android Auto its screen layout (" + (SystemClock.uptimeMillis() - t) + " ms)");
        }
        return tpl;
    }

    private Action stripAction(int icon, Runnable run) {
        return new Action.Builder()
                .setIcon(new CarIcon.Builder(IconCompat.createWithResource(getCarContext(), icon)).build())
                .setOnClickListener(run::run)
                .build();
    }

    // ---------------------------------------------------------------- drawing (render thread)

    /** Safe to call from any thread: the work happens on the render thread. */
    void relayout() {
        render.post(this::relayoutNow);
    }

    private void relayoutNow() {
        CarContext car = getCarContext();
        long t = SystemClock.uptimeMillis();
        view.dismissEnabled = Prefs.dismissEnabled(car);
        view.speakingKey = Speaker.get(car).speakingKey();
        String state;
        if (!NotifListener.hasAccess(car)) {
            view.showMessage("Notification access needed",
                    "On your phone, open AA Notification Shade and turn on notification access.");
            state = "no notification access";
        } else {
            NotifListener l = NotifListener.sInstance;
            StatusBarNotification[] active = null;
            RankingMap ranking = null;
            if (l != null) {
                try {
                    active = l.getActiveNotifications();
                    ranking = l.getCurrentRanking();
                } catch (RuntimeException e) {
                    CarLog.error("notification listener not ready", e);
                    l = null;
                }
            }
            if (l == null) {
                NotifListener.ensureConnected(car);
                view.showMessage("Connecting to notifications…", null);
                state = "waiting for notification access to connect";
            } else {
                view.layout(active, ranking, Prefs.hiddenApps(car));
                state = (active == null ? 0 : active.length) + " notifications";
            }
        }
        long took = SystemClock.uptimeMillis() - t;
        if (!laidOut || took > 1000) {
            laidOut = true;
            CarLog.step("Cards laid out: " + state + " (" + took + " ms)");
        }
        updateFocusCopy();
        requestFrame();
    }

    private void requestFrame() {
        if (framePending || surface == null || choreographer == null) return;
        framePending = true;
        choreographer.postFrameCallback(frame);
    }

    private void drawNow() {
        SurfaceContainer sc = surface;
        if (sc == null) return;
        Surface s = sc.getSurface();
        if (s == null || !s.isValid()) {
            if (!surfaceProblemNoted) {
                surfaceProblemNoted = true;
                CarLog.step("Car screen surface isn't usable for drawing (" + (s == null ? "missing" : "not valid") + ")");
            }
            return;
        }
        long t = SystemClock.uptimeMillis();
        Canvas c = null;
        try {
            if (!softwareOnly) {
                try {
                    c = s.lockHardwareCanvas();   // GPU drawing: smoother scrolling
                } catch (RuntimeException e) {
                    softwareOnly = true;
                    CarLog.step("GPU drawing unavailable, using plain drawing: " + e);
                }
            }
            if (c == null) c = s.lockCanvas(null);
            view.draw(c);
        } catch (RuntimeException e) {
            CarLog.error("drawing failed", e);
        } finally {
            if (c != null) {
                try {
                    s.unlockCanvasAndPost(c);
                } catch (RuntimeException e) {
                    CarLog.error("showing the drawing failed", e);
                }
            }
        }
        long took = SystemClock.uptimeMillis() - t;
        if (!firstFrameDone) {
            firstFrameDone = true;
            CarLog.step("First picture shown on the car screen (" + took + " ms)");
        } else if (took > 500) {
            CarLog.step("Slow drawing: " + took + " ms");
        }
    }

    // ---------------------------------------------------------------- SurfaceCallback (arrive on main)

    @Override
    public void onSurfaceAvailable(@NonNull final SurfaceContainer container) {
        CarLog.step("Car screen surface ready: " + container.getWidth() + "x" + container.getHeight()
                + " at " + container.getDpi() + " dpi");
        render.post(() -> {
            surface = container;
            firstFrameDone = false;
            applyAreaOnly();
            if (!laidOut) view.showMessage("Loading notifications…", null);
            drawNow();          // something on screen straight away
            relayoutNow();      // then the real cards
        });
    }

    @Override
    public void onVisibleAreaChanged(@NonNull final Rect visibleArea) {
        CarLog.step("Visible area: " + visibleArea.toShortString());
        final Rect v = new Rect(visibleArea);
        render.post(() -> {
            visible = v;
            if (surface != null) applyArea();
        });
    }

    @Override
    public void onStableAreaChanged(@NonNull Rect stableArea) {}

    /** Render thread. The cards keep clear of Android Auto's button strip and resize with the screen. */
    private void applyAreaOnly() {
        if (surface == null) return;
        view.setScreen(surface.getWidth(), surface.getHeight(), surface.getDpi(), visible);
    }

    private void applyArea() {
        applyAreaOnly();
        relayoutNow();
    }

    @Override
    public void onSurfaceDestroyed(@NonNull SurfaceContainer container) {
        CarLog.step("Car screen surface gone");
        render.post(() -> surface = null);
    }

    @Override
    public void onScroll(final float distanceX, final float distanceY) {
        render.post(() -> {
            scroller.forceFinished(true);
            target += distanceY;
            requestFrame();
        });
    }

    @Override
    public void onFling(final float velocityX, final float velocityY) {
        render.post(() -> {
            scroller.forceFinished(true);
            // Start the fling from where the finger was heading, so it carries on without a jump.
            float max = view.maxScroll();
            float from = Math.max(0, Math.min(max, target));
            view.scrollTo(from);
            scroller.fling(0, Math.round(from), 0, Math.round(-velocityY), 0, 0, 0, Math.round(max));
            requestFrame();
        });
    }

    @Override
    public void onClick(final float x, final float y) {
        render.post(() -> {
            scroller.forceFinished(true);
            ShadeView.Hit h = view.hitTest(x, y);
            if (h == null) return;
            view.focusKey = null;   // a touch ends dial mode
            handle(h.kind, h.key);
        });
    }

    /** Render thread: open/close happens here; clear, read aloud and reply go to the main thread. */
    private void handle(int kind, final String key) {
        switch (kind) {
            case ShadeView.HIT_TOGGLE_GROUP:
                toggle(key);
                relayoutNow();
                view.reveal("g:" + key);
                target = view.scrollY();
                break;
            case ShadeView.HIT_TOGGLE_NOTIF:
                toggle(ShadeView.NOTIF_PREFIX + key);
                relayoutNow();
                view.reveal(ShadeView.NOTIF_PREFIX + key);
                target = view.scrollY();
                break;
            case ShadeView.HIT_CLEAR:
                main.post(() -> clear(key));
                break;
            case ShadeView.HIT_READ:
                main.post(() -> readAloud(key));
                break;
            case ShadeView.HIT_REPLY:
                main.post(() -> reply(key));
                break;
            default:
        }
        updateFocusCopy();
        requestFrame();
    }

    private void toggle(String k) {
        if (!view.expanded.remove(k)) view.expanded.add(k);
    }

    private void updateFocusCopy() {
        focusNotifKey = view.focusedNotificationKey();
        focusGroupKey = view.focusedGroupKey();
    }

    // ---------------------------------------------------------------- actions (main thread)

    void clear(String key) {
        Speaker sp = Speaker.get(getCarContext());
        if (key.equals(sp.speakingKey())) sp.stop();
        if (!NotifListener.clear(key)) {
            CarToast.makeText(getCarContext(), "Couldn't clear that notification", CarToast.LENGTH_SHORT).show();
        }
    }

    void readAloud(String key) {
        Speaker sp = Speaker.get(getCarContext());
        if (key.equals(sp.speakingKey())) {
            sp.stop();
            return;
        }
        StatusBarNotification sbn = NotifListener.findActive(key);
        if (sbn == null) return;
        sp.speak(key, spokenText(sbn));
    }

    void reply(String key) {
        Speaker.get(getCarContext()).stop();
        getScreenManager().push(new VoiceScreen(getCarContext(), key));
    }

    /** What "Read aloud" says: who or what it's from, then the whole notification. */
    String spokenText(StatusBarNotification sbn) {
        NotifContent.Content c = NotifContent.content(sbn, null);
        CharSequence app = NotifContent.appName(getCarContext(), sbn);
        CharSequence title = c.bigTitle != null ? c.bigTitle : c.title;
        CharSequence text = c.bigText != null ? c.bigText : c.text;
        StringBuilder sb = new StringBuilder();
        if (c.conversation && title != null) {
            sb.append(app).append(". Message from ").append(title).append(". ");
        } else {
            sb.append(app).append(". ");
            if (title != null) sb.append(title).append(". ");
        }
        if (text != null) sb.append(text);
        return sb.toString().replace("\n", ". ");
    }

    // ---------------------------------------------------------------- dial

    private void dial(final int dir) {
        render.post(() -> {
            boolean moved = view.moveFocus(dir);
            target = view.scrollY();
            updateFocusCopy();
            requestFrame();
            if (!moved && view.focusKey == null) {
                main.post(() -> CarToast.makeText(getCarContext(), "No notifications", CarToast.LENGTH_SHORT).show());
            }
        });
    }

    private void dialMore() {
        render.post(() -> {
            if (view.focusKey == null) view.moveFocus(1);
            updateFocusCopy();
            requestFrame();
            final String k = focusNotifKey, gk = focusGroupKey;
            if (k != null || gk != null) {
                main.post(() -> getScreenManager().push(new ActionsScreen(getCarContext(), this, k, gk)));
            }
        });
    }
}
