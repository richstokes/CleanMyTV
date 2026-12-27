package com.cleanmytv.launcher;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

/**
 * Handles the remote's Home and Settings buttons. Holding Home opens the launcher's options.
 *
 * Google's launcher normally owns both. The installer turns it off where that's safe, which makes
 * this app the real home screen but leaves the Settings button doing nothing. Where it can't be
 * turned off it always wins Home, so this also steps in if Google's home screen shows up.
 *
 * It only gets window changes from Google's launcher, and can't read what's on screen.
 */
public final class HomeService extends AccessibilityService {
    private static final long BOOT_WINDOW_MS = 3 * 60 * 1000;
    private static final long OPENING_MS = 10 * 1000;
    private static final long HOLD_MS = 700;
    private static volatile long openedAt = -OPENING_MS;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable held = () -> startActivity(new Intent(this, HomeActivity.class)
            .setAction(HomeActivity.OPTIONS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));

    /**
     * Call when opening an app. Google's launcher can announce itself seconds late when the TV is
     * busy, and reacting to that would pull you back out of the app.
     */
    static void opening() {
        openedAt = SystemClock.elapsedRealtime();
    }

    @Override
    protected void onServiceConnected() {
        // At boot, Google's home screen may already be up before this starts
        if (SystemClock.elapsedRealtime() < BOOT_WINDOW_MS && !isRealHome()) goHome();
    }

    @Override
    protected boolean onKeyEvent(KeyEvent e) {
        boolean pressed = e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0;
        switch (e.getKeyCode()) {
            case KeyEvent.KEYCODE_HOME:
                // Home happens straight away, so a normal press is no slower. Still holding it a
                // moment later opens the options. Timed here, as held keys don't repeat for us.
                if (pressed) {
                    goHome();
                    handler.removeCallbacks(held);
                    handler.postDelayed(held, HOLD_MS);
                } else if (e.getAction() == KeyEvent.ACTION_UP) {
                    handler.removeCallbacks(held);
                }
                return true;
            case KeyEvent.KEYCODE_SETTINGS:
                // With Google's launcher on, leave its quick settings panel alone
                if (!isRealHome()) return false;
                if (pressed) HomeActivity.open(this, new Intent(Settings.ACTION_SETTINGS));
                return true;
            default:
                return false;
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        CharSequence screen = e.getClassName();
        // HomeActivity and VanillaModeHomeActivity. Its settings panel and profile
        // picker are left alone.
        boolean late = SystemClock.elapsedRealtime() - openedAt < OPENING_MS;
        if (!late && screen != null && screen.toString().endsWith("HomeActivity")) goHome();
    }

    @Override
    public void onInterrupt() {
    }

    /** True when Android itself picks this app as Home. */
    private boolean isRealHome() {
        ResolveInfo home = getPackageManager().resolveActivity(new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY);
        return home != null && getPackageName().equals(home.activityInfo.packageName);
    }

    private void goHome() {
        startActivity(new Intent(this, HomeActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
    }
}
