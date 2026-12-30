package com.aanotificationshade.app;

import android.app.Notification;
import android.app.Person;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Bundle;
import android.os.Parcelable;
import android.service.notification.StatusBarNotification;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.StyleSpan;

import java.util.HashMap;
import java.util.Map;

/**
 * Reads what a notification says: its short and full text, avatar and picture, using the same
 * rules as Notification Shade Widget (including the chat rule: a chat with one person shows all
 * its unread messages, a channel or group only its newest).
 */
final class NotifContent {

    private static final Map<String, CharSequence> sLabelCache = new HashMap<>();

    private NotifContent() {}

    static final class Content {
        CharSequence title;      // closed notification
        CharSequence text;
        CharSequence bigTitle;   // opened notification (null means "same as closed")
        CharSequence bigText;
        Icon avatar;
        boolean conversation;
        Object picture;          // Bitmap, Icon or Uri of the picture inside the notification
        boolean expandable;      // opening it shows something the closed row does not
    }

    /** Closed rows show two lines of text; anything likely to be longer gets an arrow. */
    private static boolean overflows(CharSequence text) {
        if (TextUtils.isEmpty(text)) return false;
        if (text.length() > 70) return true;
        int breaks = 0;
        for (int i = 0; i < text.length(); i++) if (text.charAt(i) == '\n') breaks++;
        return breaks >= 2;
    }

    private static boolean differs(CharSequence big, CharSequence small) {
        if (TextUtils.isEmpty(big)) return false;
        return small == null || !big.toString().contentEquals(small);
    }

    static Content content(StatusBarNotification sbn) {
        return content(sbn, null);
    }

    /** Most messages listed for one opened chat. Older ones are dropped so the newest always fit. */
    private static final int MAX_CHAT_MESSAGES = 25;

    /**
     * Is this a chat with one person, as opposed to a channel or a group? A chat with a person
     * shows all its unread messages when opened; anything else shows only the newest.
     *
     * Android's own labels come first (group flag, conversation title). Telegram and the apps
     * built on it (Nagram and others) label a channel exactly like a one-to-one chat, so their
     * own tag is read as well: every Telegram notification carries a "dismissal id" in its
     * wearable details that starts with "tguser" for a person, "tgenc" for a secret chat with a
     * person, and "tgchat" for a group or channel. (Checked against Telegram's and Nagram's
     * source. The notification category is no help: Telegram files every chat's notification
     * under whichever chat posted last.)
     */
    private static boolean isPersonChat(StatusBarNotification sbn, Bundle ex,
                                        android.service.notification.NotificationListenerService.Ranking r) {
        if (ex.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION)) return false;
        if (ex.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE) != null) return false;
        try {
            Bundle wear = ex.getBundle("android.wearable.EXTENSIONS");
            String dismissal = wear != null ? wear.getString("dismissalId") : null;
            if (dismissal != null) {
                if (dismissal.startsWith("tgchat")) return false;
                if (dismissal.startsWith("tguser") || dismissal.startsWith("tgenc")) return true;
            }
        } catch (RuntimeException ignored) {
        }
        // Telegram-style chat shortcuts ("ndid_" + chat number): negative numbers are groups.
        String shortcut = sbn.getNotification().getShortcutId();
        if (shortcut == null && r != null && r.getConversationShortcutInfo() != null) {
            shortcut = r.getConversationShortcutInfo().getId();
        }
        if (shortcut != null && shortcut.matches(".*_-\\d+$")) return false;
        return true;
    }

    static Content content(StatusBarNotification sbn,
                           android.service.notification.NotificationListenerService.Ranking ranking) {
        Notification n = sbn.getNotification();
        Bundle ex = n.extras != null ? n.extras : new Bundle();
        Content c = new Content();
        String template = ex.getString(Notification.EXTRA_TEMPLATE);

        if (template != null && template.endsWith("$MessagingStyle")) {
            c.conversation = true;
            Parcelable[] msgs = ex.getParcelableArray(Notification.EXTRA_MESSAGES, Parcelable.class);
            CharSequence convTitle = ex.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE);
            boolean group = ex.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION) || convTitle != null;
            CharSequence senderName = null;
            CharSequence body = null;
            Person sender = null;
            Person self = ex.getParcelable(Notification.EXTRA_MESSAGING_PERSON, Person.class);
            CharSequence selfName = self != null && self.getName() != null ? self.getName() : "You";
            if (msgs != null && msgs.length > 0 && msgs[msgs.length - 1] instanceof Bundle) {
                Bundle last = (Bundle) msgs[msgs.length - 1];
                body = last.getCharSequence("text");
                sender = last.getParcelable("sender_person", Person.class);
                senderName = sender != null ? sender.getName() : last.getCharSequence("sender");
                if (TextUtils.isEmpty(body) && last.containsKey("uri")) body = "Photo";
                if (senderName == null) senderName = selfName;
            }

            if (msgs != null && msgs.length > 0 && isPersonChat(sbn, ex, ranking)) {
                // A chat with one person: opened, it lists the unread messages, oldest first, so
                // the newest one makes sense. The newest photo among them is the picture.
                SpannableStringBuilder all = new SpannableStringBuilder();
                int count = 0;
                for (int i = Math.max(0, msgs.length - MAX_CHAT_MESSAGES); i < msgs.length; i++) {
                    if (!(msgs[i] instanceof Bundle)) continue;
                    Bundle m = (Bundle) msgs[i];
                    CharSequence t = m.getCharSequence("text");
                    String type = m.getString("type");
                    Uri uri = m.getParcelable("uri", Uri.class);
                    boolean image = uri != null && type != null && type.startsWith("image/");
                    if (image) c.picture = uri;
                    if (TextUtils.isEmpty(t)) {
                        if (uri == null) continue;
                        t = image ? "Photo" : "Attachment";
                    }
                    boolean fromSelf = m.getParcelable("sender_person", Person.class) == null
                            && m.getCharSequence("sender") == null;
                    if (all.length() > 0) all.append('\n');
                    if (fromSelf) {   // your own replies are marked; hers need no label
                        int start = all.length();
                        all.append(selfName.toString());
                        all.setSpan(new StyleSpan(Typeface.BOLD), start, all.length(),
                                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        all.append(": ");
                    }
                    all.append(t.toString());
                    count++;
                }
                if (count > 0) c.bigText = all;
                c.expandable = count > 1 || c.picture != null;
            } else if (msgs != null && msgs.length > 0 && msgs[msgs.length - 1] instanceof Bundle) {
                // A channel or group: opened, only the newest message, in full. These can hold
                // days of unread posts. The picture shows only when the newest post is a photo.
                Bundle newest = (Bundle) msgs[msgs.length - 1];
                String type = newest.getString("type");
                Uri uri = newest.getParcelable("uri", Uri.class);
                if (uri != null && type != null && type.startsWith("image/")) c.picture = uri;
                c.expandable = c.picture != null;
            }
            if (body == null) body = ex.getCharSequence(Notification.EXTRA_TEXT);
            CharSequence title = group && convTitle != null ? convTitle : ex.getCharSequence(Notification.EXTRA_TITLE);
            if (title == null) title = senderName;
            c.title = title;
            if (group && senderName != null && body != null) {
                SpannableStringBuilder sb = new SpannableStringBuilder();
                sb.append(senderName.toString()).append(": ");
                sb.setSpan(new StyleSpan(Typeface.BOLD), 0, sb.length() - 2, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.append(body.toString());
                c.text = sb;
            } else {
                c.text = body;
            }
            c.avatar = n.getLargeIcon();
            if (c.avatar == null && sender != null && !group) c.avatar = sender.getIcon();
            c.text = plain(c.text, true);
            c.title = plain(c.title, false);
            if (overflows(c.text)) c.expandable = true;
            return c;
        }

        c.title = ex.getCharSequence(Notification.EXTRA_TITLE);
        c.text = ex.getCharSequence(Notification.EXTRA_TEXT);
        if (TextUtils.isEmpty(c.text)) {
            CharSequence[] lines = ex.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
            if (lines != null && lines.length > 0) c.text = lines[0];
        }
        if (TextUtils.isEmpty(c.text)) c.text = ex.getCharSequence(Notification.EXTRA_BIG_TEXT);
        if (TextUtils.isEmpty(c.title) && TextUtils.isEmpty(c.text) && n.tickerText != null) {
            c.text = n.tickerText;
        }
        c.title = plain(c.title, false);
        c.text = plain(c.text, false);

        // Opened: the long text (BigTextStyle), every line (InboxStyle), the picture (BigPictureStyle).
        c.bigTitle = plain(ex.getCharSequence(Notification.EXTRA_TITLE_BIG), false);
        CharSequence big = ex.getCharSequence(Notification.EXTRA_BIG_TEXT);
        CharSequence[] lines = ex.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
        if (!TextUtils.isEmpty(big)) {
            c.bigText = big.toString();
        } else if (lines != null && lines.length > 0) {
            StringBuilder sb = new StringBuilder();
            for (CharSequence line : lines) {
                if (TextUtils.isEmpty(line)) continue;
                if (sb.length() > 0) sb.append('\n');
                sb.append(line.toString());
            }
            c.bigText = sb.toString();
        }
        Bitmap picture = ex.getParcelable(Notification.EXTRA_PICTURE, Bitmap.class);
        if (picture != null) {
            c.picture = picture;
        } else {
            c.picture = ex.getParcelable(Notification.EXTRA_PICTURE_ICON, Icon.class);
        }
        if (c.picture != null) {
            // With a picture, the app's summary line (if it set one) replaces the short text.
            CharSequence summary = ex.getCharSequence(Notification.EXTRA_SUMMARY_TEXT);
            if (TextUtils.isEmpty(c.bigText) && !TextUtils.isEmpty(summary)) c.bigText = summary.toString();
        }
        c.expandable = c.picture != null
                || differs(c.bigText, c.text)
                || differs(c.bigTitle, c.title)
                || overflows(c.text);
        return c;
    }

    /** Drop app-supplied text styling (it can carry colors that clash with the theme). */
    private static CharSequence plain(CharSequence s, boolean keepBold) {
        if (s == null) return null;
        if (keepBold && s instanceof Spanned) return s;
        return s.toString();
    }

    static CharSequence oneLine(CharSequence title, CharSequence text) {
        SpannableStringBuilder sb = new SpannableStringBuilder();
        if (!TextUtils.isEmpty(title)) {
            sb.append(title.toString());
            sb.setSpan(new StyleSpan(Typeface.BOLD), 0, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        if (!TextUtils.isEmpty(text)) {
            if (sb.length() > 0) sb.append("  ");
            sb.append(text.toString().replace('\n', ' '));
        }
        return sb;
    }

    static boolean showsTime(Notification n) {
        return n.when != 0 && n.extras != null && n.extras.getBoolean(Notification.EXTRA_SHOW_WHEN);
    }

    static String relTime(long when, long now) {
        if (when <= 0) return "";
        long d = now - when;
        boolean future = d < -60_000;
        long a = Math.abs(d);
        long m = a / 60_000, h = m / 60, days = h / 24;
        String s;
        if (m < 1) return "now";
        else if (m < 60) s = m + "m";
        else if (h < 24) s = h + "h";
        else if (days < 7) s = days + "d";
        else if (days < 365) s = (days / 7) + "w";
        else s = (days / 365) + "y";
        return future ? "in " + s : s;
    }

    static CharSequence join(CharSequence a, CharSequence b) {
        if (TextUtils.isEmpty(a)) return TextUtils.isEmpty(b) ? "" : b;
        if (TextUtils.isEmpty(b)) return a;
        return a.toString() + " • " + b;
    }

    static CharSequence appName(Context ctx, StatusBarNotification sbn) {
        Notification n = sbn.getNotification();
        if (n.extras != null) {
            String subst = n.extras.getString("android.substName");
            if (!TextUtils.isEmpty(subst)) return subst;
        }
        String pkg = sbn.getPackageName();
        synchronized (sLabelCache) {
            CharSequence cached = sLabelCache.get(pkg);
            if (cached != null) return cached;
        }
        CharSequence label = pkg;
        try {
            PackageManager pm = ctx.getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            label = pm.getApplicationLabel(ai);
        } catch (PackageManager.NameNotFoundException ignored) {
        }
        synchronized (sLabelCache) {
            sLabelCache.put(pkg, label);
        }
        return label;
    }

    static String bundleLabel(String channel) {
        switch (channel) {
            case "android.app.promotions": return "Promotions";
            case "android.app.news": return "News";
            case "android.app.social": return "Social";
            default: return "Recommendations";
        }
    }
}
