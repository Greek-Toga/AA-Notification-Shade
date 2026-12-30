package com.aanotificationshade.app;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Bundle;
import android.service.notification.NotificationListenerService.Ranking;
import android.service.notification.NotificationListenerService.RankingMap;
import android.service.notification.StatusBarNotification;
import android.text.Layout;
import android.text.SpannableStringBuilder;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.Log;
import android.util.LruCache;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Draws the notification shade on the car screen in the widget's style: the same cards,
 * groups, count pills, chevrons and X buttons, with bigger text for reading while driving.
 *
 * It knows nothing about Android Auto: it lays the cards out for a given screen area, draws
 * them onto any Canvas at the current scroll position, and says what a tap at (x, y) hit.
 */
final class ShadeView {

    static final String TAG = NotifListener.TAG;

    /** Expand/collapse key of a single notification (groups use their group key). */
    static final String NOTIF_PREFIX = "n:";

    /** What a tap does. */
    static final int HIT_TOGGLE_GROUP = 1, HIT_TOGGLE_NOTIF = 2, HIT_CLEAR = 3, HIT_READ = 4, HIT_REPLY = 5,
            HIT_NONE = 0;

    static final class Hit {
        final int kind;
        final String key;      // group key or notification key
        final RectF rect;      // in content coordinates
        Hit(int kind, String key, RectF rect) { this.kind = kind; this.key = key; this.rect = rect; }
    }

    /** One drawn piece: a group header, a one-line preview, or one notification. */
    abstract static class Block {
        float top, height;
        float rTop, rBottom;           // corner radii
        String focusKey;               // what the dial highlight lands on (null: not a stop)
        int tapKind = HIT_NONE;        // what a tap anywhere else on the piece does
        String tapKey;
        final List<Hit> hits = new ArrayList<>();
        abstract void draw(Canvas c, float y);
    }

    /** Longest text shown for one opened notification (it is read while parked or by voice). */
    private static final int MAX_TEXT_CHARS = 20000;
    private static final int COLLAPSED_PREVIEW_LINES = 2;

    private final Context ctx;
    private Palette pal;
    private float s = 1f;                 // pixels per dp on the car screen
    private final Rect area = new Rect(); // part of the screen not covered by Android Auto's own buttons
    private int screenW, screenH;

    private final List<Block> blocks = new ArrayList<>();
    private float contentHeight;
    private float scrollY;
    private String message, messageBody;  // shown instead of the list (setup needed, nothing to show)

    /** Open groups (group key) and open notifications (NOTIF_PREFIX + key). */
    final Set<String> expanded = new HashSet<>();
    /** Dial highlight, or null when nobody is using a dial. */
    String focusKey;
    /** The notification being read aloud, so its button says "Stop". */
    String speakingKey;
    boolean dismissEnabled = true;

    private final TextPaint pTitle = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint pText = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint pSmall = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint pPill = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint pLine = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pBmp = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path cardPath = new Path();

    private final LruCache<String, Bitmap> bitmaps = new LruCache<String, Bitmap>(48 * 1024 * 1024) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };

    ShadeView(Context ctx, boolean dark) {
        this.ctx = ctx;
        this.pal = Palette.of(ctx, dark);
        Typeface regular = Typeface.create("google-sans-text", Typeface.NORMAL);
        Typeface medium = Typeface.create("google-sans-text-medium", Typeface.NORMAL);
        if (medium == null || medium == Typeface.DEFAULT) medium = Typeface.create(Typeface.DEFAULT, 500, false);
        pTitle.setTypeface(medium);
        pPill.setTypeface(medium);
        pText.setTypeface(regular);
        pSmall.setTypeface(regular);
        pLine.setTypeface(regular);
    }

    // ---------------------------------------------------------------- setup

    void setDark(boolean dark) {
        if (dark != pal.dark) pal = Palette.of(ctx, dark);
    }

    boolean isDark() { return pal.dark; }

    /** Screen size, density and the area Android Auto leaves free. */
    void setScreen(int w, int h, int dpi, Rect visible) {
        screenW = w;
        screenH = h;
        s = Math.max(0.75f, dpi / 160f);
        if (visible != null && !visible.isEmpty()) area.set(visible); else area.set(0, 0, w, h);
        pTitle.setTextSize(dp(25));
        pText.setTextSize(dp(23));
        pSmall.setTextSize(dp(18.5f));
        pPill.setTextSize(dp(21));
        pLine.setTextSize(dp(22));
    }

    float dp(float v) { return v * s; }

    // ---------------------------------------------------------------- layout

    /** Rebuild the cards from the current shade. Keeps the scroll position. */
    void layout(StatusBarNotification[] active, RankingMap ranking, Set<String> hiddenApps) {
        message = null;
        blocks.clear();
        if (area.isEmpty()) return;
        List<ShadeModel.TopItem> items = ShadeModel.build(active, ranking, hiddenApps, true, ctx.getPackageName());
        prune(items);
        long now = System.currentTimeMillis();

        // One card per notification, strictly newest first, every card shown in full. The shade's
        // rules still decide what is visible (media players, bubbles, Do Not Disturb, chosen apps),
        // but nothing is grouped and there are no sections.
        List<ShadeModel.Entry> all = new ArrayList<>();
        for (ShadeModel.TopItem t : items) {
            if (t.isGroup()) all.addAll(t.children); else all.add(t.single);
        }
        java.util.Collections.sort(all, (a, b) -> {
            if (a.recency != b.recency) return Long.compare(b.recency, a.recency);
            return Integer.compare(a.rank, b.rank);
        });

        float y = 0;
        for (int i = 0; i < all.size(); i++) {
            boolean firstCard = blocks.isEmpty();
            boolean lastCard = i == all.size() - 1;
            float gap = firstCard ? 0 : dp(3);
            float rTop = firstCard ? dp(26) : dp(8);
            float rBottom = lastCard ? dp(26) : dp(8);
            try {
                Block b = notifBlock(all.get(i), false, y + gap, rTop, rBottom, now);
                blocks.add(b);
                y = b.top + b.height;
            } catch (RuntimeException ex) {
                // One app's malformed notification must not take the whole screen down.
                Log.w(TAG, "skipping notification", ex);
            }
        }
        contentHeight = y;
        if (blocks.isEmpty()) showMessage("No notifications", null);
        clampScroll();
    }

    void showMessage(String title, String body) {
        blocks.clear();
        message = title;
        messageBody = body;
        contentHeight = 0;
        scrollY = 0;
    }

    /** Forget open groups and notifications that no longer exist. */
    private void prune(List<ShadeModel.TopItem> items) {
        Set<String> live = new HashSet<>();
        for (ShadeModel.TopItem t : items) {
            if (t.isGroup()) {
                live.add(t.groupKey);
                for (ShadeModel.Entry k : t.children) live.add(NOTIF_PREFIX + k.key);
            } else {
                live.add(NOTIF_PREFIX + t.single.key);
            }
        }
        expanded.retainAll(live);
    }

    private float cardLeft() { return area.left + dp(12); }
    private float cardRight() { return area.right - dp(12); }

    // ---------------------------------------------------------------- group

    private float addGroup(ShadeModel.TopItem t, float y, float rTop, float rBottom, long now) {
        List<ShadeModel.Entry> kids = t.children;
        ShadeModel.Entry rep = t.summary != null ? t.summary : kids.get(0);
        boolean open = expanded.contains(t.groupKey);

        long newest = 0;
        for (ShadeModel.Entry k : kids) newest = Math.max(newest, k.recency);
        String time = NotifContent.relTime(newest, now);
        CharSequence title;
        CharSequence header;
        Bitmap icon;
        if (t.bundleChannel != null) {
            title = NotifContent.bundleLabel(t.bundleChannel);
            header = time;
            icon = bundleIcon(t.bundleChannel);
        } else {
            title = NotifContent.appName(ctx, rep.sbn);
            Notification rn = rep.sbn.getNotification();
            CharSequence sub = rn.extras != null ? rn.extras.getCharSequence(Notification.EXTRA_SUB_TEXT) : null;
            header = NotifContent.join(sub, time);
            icon = appIcon(rep.sbn);
        }
        GroupHeader h = new GroupHeader(title, header, icon, kids.size(), open, t.groupKey);
        h.top = y;
        h.rTop = rTop;
        h.rBottom = 0;
        h.focusKey = "g:" + t.groupKey;
        h.tapKind = HIT_TOGGLE_GROUP;
        h.tapKey = t.groupKey;
        h.measure();
        blocks.add(h);
        y += h.height;

        if (open) {
            for (int i = 0; i < kids.size(); i++) {
                boolean last = i == kids.size() - 1;
                Block b = notifBlock(kids.get(i), true, y, 0, last ? rBottom : 0, now);
                blocks.add(b);
                y += b.height;
            }
        } else {
            int n = Math.min(COLLAPSED_PREVIEW_LINES, kids.size());
            for (int i = 0; i < n; i++) {
                ShadeModel.Entry k = kids.get(i);
                boolean last = i == n - 1;
                NotifContent.Content c = NotifContent.content(k.sbn);
                Notification kn = k.sbn.getNotification();
                PreviewLine p = new PreviewLine(NotifContent.oneLine(c.title, c.text),
                        NotifContent.showsTime(kn) ? NotifContent.relTime(kn.when, now) : "", last);
                p.top = y;
                p.rTop = 0;
                p.rBottom = last ? rBottom : 0;
                p.tapKind = HIT_TOGGLE_GROUP;
                p.tapKey = t.groupKey;
                p.measure();
                blocks.add(p);
                y += p.height;
            }
        }
        return y;
    }

    private final class GroupHeader extends Block {
        final CharSequence title, header;
        final Bitmap icon;
        final int count;
        final boolean open;
        RectF pillRect;
        float iconSize, titleW;
        String titleShown, headerShown;

        GroupHeader(CharSequence title, CharSequence header, Bitmap icon, int count, boolean open, String gk) {
            this.title = title;
            this.header = header;
            this.icon = icon;
            this.count = count;
            this.open = open;
        }

        void measure() {
            iconSize = dp(52);
            float padT = dp(14), padB = dp(8);
            String countText = String.valueOf(count);
            float pillW = dp(16) + pPill.measureText(countText) + dp(4) + dp(30) + dp(10);
            float pillH = dp(50);
            float textX = cardLeft() + dp(16) + iconSize + dp(16);
            float textRight = cardRight() - dp(14) - pillW - dp(10);
            titleW = Math.max(dp(40), textRight - textX);
            titleShown = ellipsize(title, pTitle, titleW);
            headerShown = TextUtils.isEmpty(header) ? null : ellipsize(header, pSmall, titleW);
            float textH = lineH(pTitle) + (headerShown != null ? lineH(pSmall) : 0);
            float inner = Math.max(iconSize, Math.max(textH, pillH));
            height = padT + inner + padB;
            float pillTop = top + padT + (inner - pillH) / 2f;
            pillRect = new RectF(cardRight() - dp(14) - pillW, pillTop, cardRight() - dp(14), pillTop + pillH);
            hits.add(new Hit(HIT_TOGGLE_GROUP, tapKey, grow(pillRect, dp(12))));
        }

        @Override void draw(Canvas c, float y) {
            float padT = dp(14);
            float inner = height - padT - dp(8);
            float iconTop = y + padT + (inner - iconSize) / 2f;
            float ix = cardLeft() + dp(16);
            if (icon != null) c.drawBitmap(icon, null, new RectF(ix, iconTop, ix + iconSize, iconTop + iconSize), pBmp);
            float textX = ix + iconSize + dp(16);
            float textH = lineH(pTitle) + (headerShown != null ? lineH(pSmall) : 0);
            float ty = y + padT + (inner - textH) / 2f;
            pTitle.setColor(pal.textPrimary);
            c.drawText(titleShown, textX, ty - pTitle.ascent(), pTitle);
            if (headerShown != null) {
                pSmall.setColor(pal.textSecondary);
                c.drawText(headerShown, textX, ty + lineH(pTitle) - pSmall.ascent(), pSmall);
            }
            RectF pr = new RectF(pillRect);
            pr.offset(0, y - top);
            pFill.setColor(pal.pill);
            c.drawRoundRect(pr, pr.height() / 2f, pr.height() / 2f, pFill);
            pPill.setColor(pal.onPill);
            String countText = String.valueOf(count);
            float baseline = pr.centerY() - (pPill.ascent() + pPill.descent()) / 2f;
            c.drawText(countText, pr.left + dp(16), baseline, pPill);
            float cx = pr.left + dp(16) + pPill.measureText(countText) + dp(4);
            drawChevron(c, cx, pr.centerY() - dp(15), dp(30), !open, pal.onPill);
        }
    }

    private final class PreviewLine extends Block {
        final CharSequence line;
        final String time;
        final boolean last;
        CharSequence shown;
        StaticLayout lineLayout;

        PreviewLine(CharSequence line, String time, boolean last) {
            this.line = line;
            this.time = time;
            this.last = last;
        }

        void measure() {
            float x = cardLeft() + dp(16) + dp(52) + dp(16);
            float timeW = TextUtils.isEmpty(time) ? 0 : pSmall.measureText(time) + dp(12);
            float w = cardRight() - dp(18) - timeW - x;
            shown = TextUtils.ellipsize(line, pLine, Math.max(dp(20), w), TextUtils.TruncateAt.END);
            lineLayout = StaticLayout.Builder.obtain(shown, 0, shown.length(), pLine, (int) Math.max(1, cardRight() - x))
                    .setMaxLines(1).setEllipsize(TextUtils.TruncateAt.END).setIncludePad(false).build();
            height = dp(5) + lineH(pLine) + (last ? dp(16) : dp(5));
        }

        @Override void draw(Canvas c, float y) {
            float x = cardLeft() + dp(16) + dp(52) + dp(16);
            float base = y + dp(5) - pLine.ascent();
            pLine.setColor(pal.textSecondary);
            c.save();
            c.translate(x, base + pLine.ascent());
            lineLayout.draw(c);
            c.restore();
            if (!TextUtils.isEmpty(time)) {
                pSmall.setColor(pal.textSecondary);
                c.drawText(time, cardRight() - dp(18) - pSmall.measureText(time), base, pSmall);
            }
        }
    }

    // ---------------------------------------------------------------- one notification

    private Block notifBlock(ShadeModel.Entry e, boolean asChild, float y, float rTop, float rBottom, long now) {
        NotifBlock b = new NotifBlock(e, asChild, now);
        b.top = y;
        b.rTop = rTop;
        b.rBottom = rBottom;
        b.focusKey = NOTIF_PREFIX + e.key;
        b.measure();
        return b;
    }

    private final class NotifBlock extends Block {
        final ShadeModel.Entry e;
        final boolean asChild;
        final long now;
        NotifContent.Content content;
        boolean open, canOpen, canClear, minimized, canReply;
        Bitmap icon, side, picture;
        float iconSize, textX, textW;
        String headerShown;
        StaticLayout titleL, textL;
        float progress = -1;
        boolean indeterminate;
        RectF expandBtn, clearBtn, readBtn, replyBtn, pictureRect;
        Paint picturePaint;
        float bodyTop;

        NotifBlock(ShadeModel.Entry e, boolean asChild, long now) {
            this.e = e;
            this.asChild = asChild;
            this.now = now;
        }

        void measure() {
            StatusBarNotification sbn = e.sbn;
            Notification n = sbn.getNotification();
            Bundle ex = n.extras != null ? n.extras : new Bundle();
            content = NotifContent.content(sbn, e.ranking);
            minimized = e.ranking != null && e.ranking.getImportance() == NotificationManager.IMPORTANCE_MIN;
            // In the car every notification can be opened: that's where Read aloud lives.
            canOpen = false;
            open = true;   // always shown in full in the car
            canClear = dismissEnabled && sbn.isClearable();
            if (content.conversation) {
                for (NotifActions.Act a : NotifActions.list(n)) {
                    if (a.reply != null) { canReply = true; break; }
                }
            }
            tapKind = HIT_NONE;
            tapKey = e.key;

            float padT = asChild ? dp(10) : dp(14);
            float padB = asChild ? (rBottom > 0 ? dp(16) : dp(10)) : dp(14);
            float left = cardLeft() + dp(16);
            iconSize = asChild ? 0 : dp(52);
            textX = asChild ? left : left + iconSize + dp(16);

            // Buttons on the right: arrow, then X.
            float btn = dp(48), btnGap = dp(12);
            float right = cardRight() - dp(16);
            if (canClear) { clearBtn = new RectF(right - btn, 0, right, btn); right -= btn + btnGap; }

            // Picture or large icon on the right, like the widget.
            if (!asChild && content.avatar != null) icon = avatar(content.avatar, (int) iconSize, sbn);
            if (!asChild && icon == null) icon = appIcon(sbn);
            Icon large = content.conversation ? null : n.getLargeIcon();
            float sideSize = dp(56);
            if (large != null) side = iconBitmap(large, (int) sideSize, false, "large:" + e.key + sbn.getPostTime());
            else if (!open && content.picture != null) side = thumbnail(content.picture, (int) sideSize, e.key + sbn.getPostTime());
            if (side != null) right -= sideSize + dp(14);
            textW = Math.max(dp(60), right - textX);

            // Header line: "App • subtext • 5m" (children skip the app name, as in the shade).
            CharSequence sub = ex.getCharSequence(Notification.EXTRA_SUB_TEXT);
            String time = NotifContent.showsTime(n) ? NotifContent.relTime(n.when, now) : null;
            CharSequence header = asChild ? NotifContent.join(sub, time)
                    : NotifContent.join(NotifContent.join(NotifContent.appName(ctx, sbn), sub), time);
            if (minimized && !asChild && !open) header = NotifContent.join(header, content.title);
            headerShown = TextUtils.isEmpty(header) ? null : ellipsize(header, pSmall, textW);

            float h = 0;
            if (headerShown != null) h += lineH(pSmall);
            if (!(minimized && !asChild && !open)) {
                CharSequence title = open && !TextUtils.isEmpty(content.bigTitle) ? content.bigTitle : content.title;
                CharSequence text = open && !TextUtils.isEmpty(content.bigText) ? content.bigText : content.text;
                if (text != null && text.length() > MAX_TEXT_CHARS) {
                    text = new SpannableStringBuilder(text, 0, MAX_TEXT_CHARS).append("…");
                }
                if (!TextUtils.isEmpty(title)) {
                    titleL = layoutText(title, pTitle, (int) textW, open ? 3 : 1);
                    h += titleL.getHeight() + dp(2);
                }
                if (!TextUtils.isEmpty(text)) {
                    textL = layoutText(text, pText, (int) textW, open ? 2000 : 2);
                    h += textL.getHeight();
                }
                int max = ex.getInt(Notification.EXTRA_PROGRESS_MAX, 0);
                indeterminate = ex.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE);
                if (max > 0 || indeterminate) {
                    progress = max > 0 ? Math.min(1f, ex.getInt(Notification.EXTRA_PROGRESS, 0) / (float) max) : 0;
                    h += dp(18);
                }
            }
            float inner = Math.max(h, Math.max(iconSize, side != null ? sideSize : 0));
            inner = Math.max(inner, btn);
            bodyTop = padT;
            float y = padT + inner;

            // Buttons: centred on a closed row, at the top of an opened one (as in the widget).
            float by = open ? padT : padT + (inner - btn) / 2f;
            if (clearBtn != null) clearBtn.offset(0, by);

            if (open) {
                float exW = cardRight() - dp(16) - textX;
                if (content.picture != null) {
                    Bitmap pic = picture(content.picture, (int) exW, e.key + sbn.getPostTime());
                    if (pic != null) {
                        picture = pic;
                        float ph = exW * pic.getHeight() / (float) pic.getWidth();
                        float maxH = Math.max(dp(160), area.height() * 0.85f);
                        float pw = exW;
                        if (ph > maxH) { pw = exW * maxH / ph; ph = maxH; }
                        y += dp(12);
                        pictureRect = new RectF(textX, y, textX + pw, y + ph);
                        y += ph;
                    }
                }
                // The car's own buttons under the text: read it aloud, and reply by voice to chats.
                y += dp(14);
                float pillH = dp(56);
                float x = textX;
                float readW = dp(20) + dp(28) + dp(10) + pPill.measureText("Stop reading") + dp(22);
                readBtn = new RectF(x, y, x + readW, y + pillH);
                x += readW + dp(12);
                if (canReply) {
                    float replyW = dp(20) + dp(28) + dp(10) + pPill.measureText("Reply by voice") + dp(22);
                    if (x + replyW > cardRight() - dp(16)) {   // narrow screen: next row
                        x = textX;
                        y += pillH + dp(10);
                    }
                    replyBtn = new RectF(x, y, x + replyW, y + pillH);
                }
                y += pillH;
            }
            height = y + padB;

            // Hits, moved to content coordinates.
            if (clearBtn != null) hits.add(new Hit(HIT_CLEAR, e.key, grow(shift(clearBtn), dp(8))));
            if (readBtn != null) hits.add(new Hit(HIT_READ, e.key, grow(shift(readBtn), dp(6))));
            if (replyBtn != null) hits.add(new Hit(HIT_REPLY, e.key, grow(shift(replyBtn), dp(6))));
        }

        private RectF shift(RectF r) {
            RectF o = new RectF(r);
            o.offset(0, top);
            return o;
        }

        @Override void draw(Canvas c, float y) {
            float ty = y + bodyTop;
            if (icon != null) {
                float ix = cardLeft() + dp(16);
                c.drawBitmap(icon, null, new RectF(ix, ty, ix + iconSize, ty + iconSize), pBmp);
            }
            if (headerShown != null) {
                pSmall.setColor(pal.textSecondary);
                c.drawText(headerShown, textX, ty - pSmall.ascent(), pSmall);
                ty += lineH(pSmall);
            }
            if (titleL != null) {
                pTitle.setColor(pal.textPrimary);
                c.save();
                c.translate(textX, ty);
                titleL.draw(c);
                c.restore();
                ty += titleL.getHeight() + dp(2);
            }
            if (textL != null) {
                pText.setColor(pal.textSecondary);
                c.save();
                c.translate(textX, ty);
                textL.draw(c);
                c.restore();
                ty += textL.getHeight();
            }
            if (progress >= 0) {
                RectF track = new RectF(textX, ty + dp(8), textX + textW, ty + dp(14));
                pFill.setColor(pal.track);
                c.drawRoundRect(track, dp(3), dp(3), pFill);
                if (!indeterminate) {
                    pFill.setColor(pal.accent);
                    c.drawRoundRect(new RectF(track.left, track.top, track.left + track.width() * progress, track.bottom),
                            dp(3), dp(3), pFill);
                }
            }
            if (side != null) {
                float sz = dp(56);
                float sx = (clearBtn != null ? clearBtn.left - dp(12) : cardRight() - dp(16)) - sz;
                c.drawBitmap(side, null, new RectF(sx, y + bodyTop, sx + sz, y + bodyTop + sz), pBmp);
            }
            float dy = y;
            if (clearBtn != null) drawRoundButton(c, offset(clearBtn, dy), "x");
            if (pictureRect != null && picture != null) {
                RectF pr = offset(pictureRect, dy);
                if (picturePaint == null) {
                    picturePaint = new Paint(pBmp);
                    picturePaint.setShader(new BitmapShader(picture, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
                }
                Matrix3.scaleShader(picturePaint, picture, pr);
                c.drawRoundRect(pr, dp(14), dp(14), picturePaint);
            }
            if (readBtn != null) {
                boolean speaking = e.key.equals(speakingKey);
                drawPillButton(c, offset(readBtn, dy), speaking ? "stop" : "speaker",
                        speaking ? "Stop reading" : "Read aloud");
            }
            if (replyBtn != null) drawPillButton(c, offset(replyBtn, dy), "mic", "Reply by voice");
        }
    }

    // ---------------------------------------------------------------- drawing

    /** Draw the whole screen at the current scroll position. */
    void draw(Canvas c) {
        c.drawColor(pal.bg);
        if (message != null) {
            drawMessage(c);
            return;
        }
        float originY = area.top + dp(12) - scrollY;
        c.save();
        c.clipRect(area);
        // Card backgrounds first, merged per card so the pieces of a group read as one card.
        pFill.setColor(pal.card);
        Path p = cardPath;
        for (Block b : blocks) {
            float y = originY + b.top;
            if (y + b.height < area.top || y > area.bottom) continue;
            p.reset();
            float[] radii = {b.rTop, b.rTop, b.rTop, b.rTop, b.rBottom, b.rBottom, b.rBottom, b.rBottom};
            // Overlap pieces by a pixel so no seam shows between them.
            p.addRoundRect(new RectF(cardLeft(), y, cardRight(), y + b.height + (b.rBottom == 0 ? 1 : 0)),
                    radii, Path.Direction.CW);
            c.drawPath(p, pFill);
        }
        for (Block b : blocks) {
            float y = originY + b.top;
            if (y + b.height < area.top || y > area.bottom) continue;
            b.draw(c, y);
        }
        // Dial highlight.
        if (focusKey != null) {
            Block f = focused();
            if (f != null) {
                float y = originY + f.top;
                Paint ring = ringPaint;
                ring.setStyle(Paint.Style.STROKE);
                ring.setStrokeWidth(dp(4));
                ring.setColor(pal.accent);
                float r = Math.max(dp(8), Math.max(f.rTop, f.rBottom));
                c.drawRoundRect(new RectF(cardLeft() + dp(2), y + dp(2), cardRight() - dp(2), y + f.height - dp(2)),
                        r, r, ring);
            }
        }
        // Scroll position hint at the right edge.
        float visible = area.height() - dp(24);
        if (contentHeight > visible) {
            float trackH = area.height() - dp(24);
            float thumbH = Math.max(dp(40), trackH * visible / contentHeight);
            float pos = maxScroll() <= 0 ? 0 : scrollY / maxScroll();
            float ty = area.top + dp(12) + (trackH - thumbH) * pos;
            pFill.setColor(pal.textSecondary);
            pFill.setAlpha(110);
            c.drawRoundRect(new RectF(area.right - dp(7), ty, area.right - dp(3), ty + thumbH), dp(2), dp(2), pFill);
            pFill.setAlpha(255);
        }
        c.restore();
    }

    private void drawMessage(Canvas c) {
        float w = Math.max(dp(100), area.width() - dp(64));
        pTitle.setColor(pal.textPrimary);
        StaticLayout t = layoutText(message, pTitle, (int) w, 4);
        StaticLayout b = TextUtils.isEmpty(messageBody) ? null : layoutText(messageBody, pText, (int) w, 8);
        float total = t.getHeight() + (b != null ? dp(10) + b.getHeight() : 0);
        float y = area.top + (area.height() - total) / 2f;
        float x = area.left + (area.width() - w) / 2f;
        c.save();
        c.translate(x, y);
        drawCentered(c, t, w);
        if (b != null) {
            c.translate(0, t.getHeight() + dp(10));
            pText.setColor(pal.textSecondary);
            drawCentered(c, b, w);
        }
        c.restore();
    }

    private void drawCentered(Canvas c, StaticLayout l, float w) {
        StaticLayout centered = StaticLayout.Builder.obtain(l.getText(), 0, l.getText().length(), l.getPaint(), (int) w)
                .setAlignment(Layout.Alignment.ALIGN_CENTER).build();
        centered.draw(c);
    }

    private void drawRoundButton(Canvas c, RectF r, String glyph) {
        pFill.setColor(pal.pill);
        c.drawOval(r, pFill);
        float g = r.width() * 0.62f;
        float gx = r.centerX() - g / 2f, gy = r.centerY() - g / 2f;
        if ("x".equals(glyph)) {
            drawGlyph(c, R.drawable.ic_close, gx + g * 0.12f, gy + g * 0.12f, g * 0.76f, pal.onPill);
        } else {
            drawChevron(c, gx, gy, g, "more".equals(glyph), pal.onPill);
        }
    }

    private void drawPillButton(Canvas c, RectF r, String glyph, String label) {
        pFill.setColor(pal.pill);
        c.drawRoundRect(r, r.height() / 2f, r.height() / 2f, pFill);
        int res = "mic".equals(glyph) ? R.drawable.ic_mic
                : "stop".equals(glyph) ? R.drawable.ic_stop : R.drawable.ic_volume;
        float g = dp(28);
        drawGlyph(c, res, r.left + dp(20), r.centerY() - g / 2f, g, pal.onPill);
        pPill.setColor(pal.onPill);
        float baseline = r.centerY() - (pPill.ascent() + pPill.descent()) / 2f;
        c.drawText(label, r.left + dp(20) + g + dp(10), baseline, pPill);
    }

    private void drawChevron(Canvas c, float x, float y, float size, boolean down, int color) {
        drawGlyph(c, down ? R.drawable.ic_expand_more : R.drawable.ic_expand_less, x, y, size, color);
    }

    private final android.util.SparseArray<Drawable> glyphs = new android.util.SparseArray<>();
    private final android.util.SparseArray<PorterDuffColorFilter> tints = new android.util.SparseArray<>();

    private void drawGlyph(Canvas c, int res, float x, float y, float size, int color) {
        Drawable d = glyphs.get(res);
        if (d == null) {
            d = ctx.getDrawable(res);
            if (d == null) return;
            d = d.mutate();
            glyphs.put(res, d);
        }
        PorterDuffColorFilter tint = tints.get(color);
        if (tint == null) {
            tint = new PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN);
            tints.put(color, tint);
        }
        d.setColorFilter(tint);
        d.setBounds(Math.round(x), Math.round(y), Math.round(x + size), Math.round(y + size));
        d.draw(c);
    }

    /** Draw text that may carry bold spans (sender names) on one line. */
    private void drawSpanned(Canvas c, CharSequence text, float x, float baseline, TextPaint p) {
        StaticLayout l = StaticLayout.Builder.obtain(text, 0, text.length(), p, (int) Math.max(1, cardRight() - x))
                .setMaxLines(1).setEllipsize(TextUtils.TruncateAt.END).setIncludePad(false).build();
        c.save();
        c.translate(x, baseline + p.ascent());
        l.draw(c);
        c.restore();
    }

    // ---------------------------------------------------------------- scrolling and taps

    float maxScroll() {
        return Math.max(0, contentHeight + dp(24) - area.height());
    }

    float scrollY() { return scrollY; }

    void scrollTo(float y) {
        scrollY = y;
        clampScroll();
    }

    void scrollBy(float dy) { scrollTo(scrollY + dy); }

    private void clampScroll() {
        if (scrollY > maxScroll()) scrollY = maxScroll();
        if (scrollY < 0) scrollY = 0;
    }

    /** What a tap at screen point (x, y) hits: a button, or the piece of card under the finger. */
    Hit hitTest(float x, float y) {
        if (message != null || !area.contains((int) x, (int) y)) return null;
        float cy = y - (area.top + dp(12)) + scrollY;
        // Buttons first, nearest one wins (their touch areas are larger than they look).
        Hit best = null;
        float bestD = Float.MAX_VALUE;
        for (Block b : blocks) {
            for (Hit h : b.hits) {
                if (h.rect.contains(x, cy)) {
                    float d = Math.abs(h.rect.centerX() - x) + Math.abs(h.rect.centerY() - cy);
                    if (d < bestD) { bestD = d; best = h; }
                }
            }
        }
        if (best != null) return best;
        if (x < cardLeft() || x > cardRight()) return null;
        for (Block b : blocks) {
            if (cy >= b.top && cy < b.top + b.height && b.tapKind != HIT_NONE) {
                return new Hit(b.tapKind, b.tapKey, new RectF(cardLeft(), b.top, cardRight(), b.top + b.height));
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- dial

    /** The places the dial highlight stops, top to bottom. */
    List<Block> stops() {
        List<Block> out = new ArrayList<>();
        for (Block b : blocks) if (b.focusKey != null) out.add(b);
        return out;
    }

    Block focused() {
        if (focusKey == null) return null;
        for (Block b : blocks) if (focusKey.equals(b.focusKey)) return b;
        return null;
    }

    /** Move the highlight one stop up or down (and scroll so it shows). Returns false at the ends. */
    boolean moveFocus(int dir) {
        List<Block> stops = stops();
        if (stops.isEmpty()) return false;
        Block cur = focused();
        int i = cur == null ? -1 : stops.indexOf(cur);
        if (cur == null) {
            // Start at the first piece on screen.
            float top = scrollY;
            for (int k = 0; k < stops.size(); k++) {
                if (stops.get(k).top + stops.get(k).height > top) { i = k; break; }
            }
            if (i < 0) i = 0;
        } else {
            Block b = cur;
            float viewTop = scrollY, viewBottom = scrollY + area.height() - dp(24);
            // A tall opened notification scrolls through itself before the highlight moves on.
            if (dir > 0 && b.top + b.height > viewBottom + 1) {
                scrollBy(Math.min(area.height() * 0.6f, b.top + b.height - viewBottom));
                return true;
            }
            if (dir < 0 && b.top < viewTop - 1) {
                scrollBy(-Math.min(area.height() * 0.6f, viewTop - b.top));
                return true;
            }
            int n = i + dir;
            if (n < 0 || n >= stops.size()) return false;
            i = n;
        }
        Block next = stops.get(i);
        focusKey = next.focusKey;
        ensureVisible(next);
        return true;
    }

    /** Key of the notification under the highlight (null for a group header). */
    String focusedNotificationKey() {
        return focusKey != null && focusKey.startsWith(NOTIF_PREFIX) ? focusKey.substring(NOTIF_PREFIX.length()) : null;
    }

    /** Group key under the highlight, if it is on a group header. */
    String focusedGroupKey() {
        return focusKey != null && focusKey.startsWith("g:") ? focusKey.substring(2) : null;
    }

    void ensureVisible(Block b) {
        float viewH = area.height() - dp(24);
        if (b.top < scrollY) scrollTo(b.top);
        else if (b.top + b.height > scrollY + viewH) scrollTo(Math.min(b.top, b.top + b.height - viewH));
    }

    /** Keep the piece the user just opened or closed on screen. */
    void reveal(String focusKeyOf) {
        for (Block b : blocks) {
            if (focusKeyOf.equals(b.focusKey)) {
                float viewH = area.height() - dp(24);
                if (b.top < scrollY || b.top > scrollY + viewH - dp(60)) scrollTo(b.top);
                return;
            }
        }
    }

    // ---------------------------------------------------------------- text helpers

    private float lineH(TextPaint p) {
        Paint.FontMetrics fm = p.getFontMetrics();
        return fm.descent - fm.ascent;
    }

    private String ellipsize(CharSequence s, TextPaint p, float w) {
        return TextUtils.ellipsize(s.toString().replace('\n', ' '), p, Math.max(1, w), TextUtils.TruncateAt.END).toString();
    }

    private StaticLayout layoutText(CharSequence text, TextPaint p, int width, int maxLines) {
        return StaticLayout.Builder.obtain(text, 0, text.length(), p, Math.max(1, width))
                .setMaxLines(maxLines)
                .setEllipsize(TextUtils.TruncateAt.END)
                .setIncludePad(false)
                .setLineSpacing(0, 1.08f)
                .build();
    }

    private static RectF grow(RectF r, float by) {
        return new RectF(r.left - by, r.top - by, r.right + by, r.bottom + by);
    }

    private static RectF offset(RectF r, float dy) {
        RectF o = new RectF(r);
        o.offset(0, dy);
        return o;
    }

    // ---------------------------------------------------------------- images

    /**
     * The app's own full-color launcher icon, as the shade shows it. Apps with no launcher icon
     * (Android System and similar) get the notification's small icon in a colored circle.
     */
    private Bitmap appIcon(StatusBarNotification sbn) {
        int size = Math.round(dp(52));
        String pkg = sbn.getPackageName();
        String k = "app:" + pkg + ":" + size + ":" + pal.dark;
        Bitmap cached = bitmaps.get(k);
        if (cached != null) return cached;
        Bitmap out = null;
        try {
            PackageManager pm = ctx.getPackageManager();
            Intent launch = pm.getLaunchIntentForPackage(pkg);
            if (launch != null) {
                Drawable d = pm.getActivityIcon(launch);
                if (d != null) out = draw(d, size, false);
            }
        } catch (PackageManager.NameNotFoundException | RuntimeException ignored) {
        }
        if (out == null) {
            Notification n = sbn.getNotification();
            int circle = pal.iconCircle, glyph = pal.onIconCircle;
            if (n.color != Notification.COLOR_DEFAULT && Color.alpha(n.color) != 0) {
                circle = n.color | 0xFF000000;
                glyph = Color.luminance(circle) > 0.5 ? 0xFF1B1B1F : 0xFFFFFFFF;
            }
            out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(out);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setColor(circle);
            c.drawOval(new RectF(0, 0, size, size), p);
            try {
                Drawable d = n.getSmallIcon() != null ? n.getSmallIcon().loadDrawable(ctx) : null;
                if (d != null) {
                    d = d.mutate();
                    d.setColorFilter(new PorterDuffColorFilter(glyph, PorterDuff.Mode.SRC_IN));
                    int inset = Math.round(size * 0.22f);
                    d.setBounds(inset, inset, size - inset, size - inset);
                    d.draw(c);
                }
            } catch (RuntimeException ignored) {
            }
        }
        bitmaps.put(k, out);
        return out;
    }

    private Bitmap bundleIcon(String channel) {
        int size = Math.round(dp(52));
        String k = "bundle:" + channel + ":" + size + ":" + pal.dark;
        Bitmap cached = bitmaps.get(k);
        if (cached != null) return cached;
        int res;
        switch (channel) {
            case "android.app.promotions": res = R.drawable.ic_bundle_promotions; break;
            case "android.app.news": res = R.drawable.ic_bundle_news; break;
            case "android.app.social": res = R.drawable.ic_bundle_social; break;
            default: res = R.drawable.ic_bundle_recs;
        }
        Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(pal.iconCircle);
        c.drawOval(new RectF(0, 0, size, size), p);
        int inset = Math.round(size * 0.24f);
        drawGlyph(c, res, inset, inset, size - 2 * inset, pal.onIconCircle);
        bitmaps.put(k, out);
        return out;
    }

    private Bitmap avatar(Icon icon, int size, StatusBarNotification sbn) {
        return iconBitmap(icon, size, true, "av:" + sbn.getKey() + ":" + sbn.getPostTime());
    }

    private Bitmap iconBitmap(Icon icon, int size, boolean circle, String key) {
        String k = key + ":" + size;
        Bitmap cached = bitmaps.get(k);
        if (cached != null) return cached;
        try {
            Drawable d = icon.loadDrawable(ctx);
            if (d == null) return null;
            Bitmap b = draw(d, size, true);
            Bitmap out = clip(b, size, circle);
            bitmaps.put(k, out);
            return out;
        } catch (RuntimeException | OutOfMemoryError e) {
            return null;
        }
    }

    private Bitmap thumbnail(Object source, int size, String key) {
        String k = "thumb:" + key + ":" + size;
        Bitmap cached = bitmaps.get(k);
        if (cached != null) return cached;
        Bitmap src = source(source);
        if (src == null) return null;
        Bitmap out = clip(draw(new BitmapDrawable(ctx.getResources(), src), size, true), size, false);
        bitmaps.put(k, out);
        return out;
    }

    /** The picture inside a notification, scaled to the card. Tall ones are cropped to a square, as in the widget. */
    private Bitmap picture(Object source, int width, String key) {
        String k = "pic:" + key + ":" + width;
        Bitmap cached = bitmaps.get(k);
        if (cached != null) return cached;
        Bitmap src = source(source);
        if (src == null) return null;
        try {
            int sw = src.getWidth(), sh = src.getHeight();
            if (sw <= 0 || sh <= 0) return null;
            int cropH = Math.min(sh, sw);
            int top = (sh - cropH) / 2;
            float scale = Math.min(1f, width / (float) sw);
            int w = Math.max(1, Math.round(sw * scale)), h = Math.max(1, Math.round(cropH * scale));
            Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            new Canvas(out).drawBitmap(src, new Rect(0, top, sw, top + cropH), new Rect(0, 0, w, h), pBmp);
            bitmaps.put(k, out);
            return out;
        } catch (RuntimeException | OutOfMemoryError e) {
            Log.w(TAG, "picture skipped", e);
            return null;
        }
    }

    private Bitmap source(Object source) {
        try {
            Bitmap src = null;
            if (source instanceof Bitmap) src = (Bitmap) source;
            else if (source instanceof Icon) {
                Drawable d = ((Icon) source).loadDrawable(ctx);
                if (d instanceof BitmapDrawable) src = ((BitmapDrawable) d).getBitmap();
                else if (d != null) {
                    int w = Math.max(1, Math.min(1440, d.getIntrinsicWidth()));
                    int h = Math.max(1, Math.min(1440, d.getIntrinsicHeight()));
                    src = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                    d.setBounds(0, 0, w, h);
                    d.draw(new Canvas(src));
                }
            } else if (source instanceof Uri) {
                src = decode((Uri) source);
            }
            if (src != null && src.getConfig() == Bitmap.Config.HARDWARE) src = src.copy(Bitmap.Config.ARGB_8888, false);
            return src != null && !src.isRecycled() ? src : null;
        } catch (RuntimeException | OutOfMemoryError e) {
            Log.w(TAG, "picture not readable", e);
            return null;
        }
    }

    /** Read a photo a chat app attached to a message. Android lets notification listeners open these. */
    private Bitmap decode(Uri uri) {
        String k = "uri:" + uri;
        Bitmap cached = bitmaps.get(k);
        if (cached != null) return cached;
        try {
            ImageDecoder.Source source = ImageDecoder.createSource(ctx.getContentResolver(), uri);
            Bitmap b = ImageDecoder.decodeBitmap(source, (decoder, info, s1) -> {
                decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                int longest = Math.max(info.getSize().getWidth(), info.getSize().getHeight());
                int sample = 1;
                while (longest / sample > 2400) sample *= 2;
                decoder.setTargetSampleSize(sample);
            });
            if (b != null) bitmaps.put(k, b);
            return b;
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "photo not readable", e);
            return null;
        }
    }

    /** Draw a drawable into a square bitmap, centre-cropped if asked. */
    private static Bitmap draw(Drawable d, int size, boolean crop) {
        Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        int iw = d.getIntrinsicWidth(), ih = d.getIntrinsicHeight();
        if (crop && iw > 0 && ih > 0) {
            float scale = Math.max(size / (float) iw, size / (float) ih);
            int w = Math.round(iw * scale), h = Math.round(ih * scale);
            int l = (size - w) / 2, t = (size - h) / 2;
            d.setBounds(l, t, l + w, t + h);
        } else {
            d.setBounds(0, 0, size, size);
        }
        d.draw(c);
        return b;
    }

    private static Bitmap clip(Bitmap src, int size, boolean circle) {
        Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas co = new Canvas(out);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        RectF r = new RectF(0, 0, size, size);
        if (circle) co.drawOval(r, p);
        else co.drawRoundRect(r, size * 0.22f, size * 0.22f, p);
        return out;
    }

    /** Scales a bitmap shader so the picture fills a rectangle. */
    private static final class Matrix3 {
        static void scaleShader(Paint p, Bitmap b, RectF r) {
            android.graphics.Matrix m = new android.graphics.Matrix();
            m.setScale(r.width() / b.getWidth(), r.height() / b.getHeight());
            m.postTranslate(r.left, r.top);
            p.getShader().setLocalMatrix(m);
        }
    }
}
