package com.aanotificationshade.app;

import android.service.notification.StatusBarNotification;

import androidx.annotation.NonNull;
import androidx.car.app.CarContext;
import androidx.car.app.Screen;
import androidx.car.app.model.Action;
import androidx.car.app.model.Header;
import androidx.car.app.model.ItemList;
import androidx.car.app.model.ListTemplate;
import androidx.car.app.model.Row;
import androidx.car.app.model.Template;

import java.util.ArrayList;
import java.util.List;

/**
 * "More" on the dial button strip: the highlighted notification's actions as a plain list,
 * which a dial can move through. (On a touchscreen the same buttons are on the card itself.)
 */
final class ActionsScreen extends Screen {

    private final ShadeScreen shade;
    private final String key;       // notification key, or null for a group
    private final String groupKey;  // group key, or null for a notification

    ActionsScreen(@NonNull CarContext car, ShadeScreen shade, String key, String groupKey) {
        super(car);
        this.shade = shade;
        this.key = key;
        this.groupKey = groupKey;
    }

    @NonNull
    @Override
    public Template onGetTemplate() {
        ItemList.Builder list = new ItemList.Builder();
        String title = "Notification";
        if (key != null) {
            StatusBarNotification sbn = NotifListener.findActive(key);
            if (sbn == null) {
                list.setNoItemsMessage("This notification is gone.");
            } else {
                NotifContent.Content c = NotifContent.content(sbn, null);
                if (c.title != null) title = c.title.toString();
                boolean speaking = key.equals(Speaker.get(getCarContext()).speakingKey());
                list.addItem(row(speaking ? "Stop reading" : "Read aloud", () -> {
                    shade.readAloud(key);
                    getScreenManager().pop();
                }));
                if (c.conversation && canReply(sbn)) {
                    list.addItem(row("Reply by voice", () -> {
                        getScreenManager().pop();
                        shade.reply(key);
                    }));
                }
                if (Prefs.dismissEnabled(getCarContext()) && sbn.isClearable()) {
                    list.addItem(row("Clear", () -> {
                        shade.clear(key);
                        getScreenManager().pop();
                    }));
                }
            }
        } else {
            final List<String> keys = groupKeys();
            title = "Group";
            if (keys.isEmpty()) {
                list.setNoItemsMessage("Nothing here can be cleared.");
            } else {
                list.addItem(row("Clear all " + keys.size(), () -> {
                    for (String k : keys) shade.clear(k);
                    getScreenManager().pop();
                }));
            }
        }
        return new ListTemplate.Builder()
                .setHeader(new Header.Builder().setTitle(title).setStartHeaderAction(Action.BACK).build())
                .setSingleList(list.build())
                .build();
    }

    private static Row row(String text, Runnable run) {
        return new Row.Builder().setTitle(text).setOnClickListener(run::run).build();
    }

    private static boolean canReply(StatusBarNotification sbn) {
        for (NotifActions.Act a : NotifActions.list(sbn.getNotification())) if (a.reply != null) return true;
        return false;
    }

    /** The clearable notifications in the highlighted group. */
    private List<String> groupKeys() {
        List<String> out = new ArrayList<>();
        NotifListener l = NotifListener.sInstance;
        if (l == null) return out;
        try {
            for (ShadeModel.TopItem t : ShadeModel.build(l.getActiveNotifications(), l.getCurrentRanking(),
                    Prefs.hiddenApps(getCarContext()), true, getCarContext().getPackageName())) {
                if (t.isGroup() && groupKey.equals(t.groupKey)) {
                    for (ShadeModel.Entry e : t.children) if (e.sbn.isClearable()) out.add(e.key);
                }
            }
        } catch (RuntimeException ignored) {
        }
        return out;
    }
}
