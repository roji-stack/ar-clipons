package io.github.rojistack.arclipons.apps;

import android.view.Surface;

/**
 * Runs in a Shizuku user-service process with shell (adb) privileges: owns the virtual displays
 * that real apps are launched onto, and injects input into them. See AppHostService.
 */
interface IAppHost {
    /** Called by Shizuku when the service is unbound with remove = true. Fixed transaction code. */
    void destroy() = 16777114;

    /** Creates a trusted virtual display rendering into [surface]. Returns its display id. */
    int createDisplay(String name, int width, int height, int dpi, in Surface surface) = 1;

    /** Swap the display's output surface. null = paused (display reports OFF, apps on it stop). */
    void setSurface(int displayId, in Surface surface) = 2;

    void releaseDisplay(int displayId) = 3;

    /** `am start` [component] on the display. Returns "" on success, else the error text. */
    String launch(int displayId, String component) = 4;

    oneway void injectMotion(int displayId, int action, float x, float y, long downTime) = 5;

    oneway void injectKey(int displayId, int keyCode) = 6;

    /** Sets an external display's preferred mode. Returns "" on success, else the error text. */
    String setDisplayMode(int displayId, int width, int height, float refreshHz) = 7;
}
