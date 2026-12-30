package com.aanotificationshade.app;

import android.content.Intent;
import android.content.res.Configuration;

import androidx.car.app.CarAppService;
import androidx.car.app.Screen;
import androidx.car.app.Session;
import androidx.car.app.validation.HostValidator;

/**
 * The entry point Android Auto connects to. The app registers as a navigation app, because
 * Android Auto only gives navigation apps a blank screen to draw on; it draws the notification
 * shade there instead of a map.
 */
public final class CarShadeService extends CarAppService {

    @Override
    public void onCreate() {
        super.onCreate();
        CarLog.init(this);
        CarLog.step("---- Android Auto connected to the app ----");
    }

    @Override
    public void onDestroy() {
        CarLog.step("Android Auto disconnected from the app");
        super.onDestroy();
    }

    @Override
    public HostValidator createHostValidator() {
        // Sideloaded and used only with Android Auto on the owner's phone.
        return HostValidator.ALLOW_ALL_HOSTS_VALIDATOR;
    }

    @Override
    public Session onCreateSession() {
        CarLog.step("Car session: starting");
        return new ShadeSession();
    }

    static final class ShadeSession extends Session {
        private ShadeScreen screen;

        @Override
        public Screen onCreateScreen(Intent intent) {
            try {
                screen = new ShadeScreen(getCarContext());
            } catch (RuntimeException e) {
                CarLog.error("couldn't create the car screen", e);
                throw e;
            }
            return screen;
        }

        @Override
        public void onCarConfigurationChanged(Configuration newConfiguration) {
            // Day and night mode follow the car.
            if (screen != null) screen.onCarConfigurationChanged();
        }
    }
}
