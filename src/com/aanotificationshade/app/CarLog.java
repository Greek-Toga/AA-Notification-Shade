package com.aanotificationshade.app;

import android.content.Context;
import android.util.Log;

/**
 * Short notes about what happens in the car, written to the phone's system log under the
 * AAShade tag (readable over ADB if something ever needs diagnosing). Nothing is kept on the phone.
 */
final class CarLog {

    static final String TAG = NotifListener.TAG;

    private CarLog() {}

    static void init(Context c) {}

    static void step(String msg) { Log.i(TAG, msg); }

    static void error(String msg, Throwable e) { Log.w(TAG, msg, e); }
}
