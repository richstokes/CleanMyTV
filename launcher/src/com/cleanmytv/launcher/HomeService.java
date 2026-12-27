package com.cleanmytv.launcher;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

/**
 * Makes this app the home screen in practice.
 *
 * Google TV's launcher claims Home at a higher priority than a normal app is allowed, so choosing
 * another default is ignored. Disabling it doesn't help either: Home then goes to Google's
 * recovery screen. So this catches the Home button, and steps in if Google's home screen shows up.
 *
 * It only gets window changes from Google's launcher, and can't read what's on screen.
 */
public final class HomeService extends AccessibilityService {
    private static final long BOOT_WINDOW_MS = 3 * 60 * 1000;
    private static final long OPENING_MS = 10 * 1000;
    private static volatile long openedAt = -OPENING_MS;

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
        if (SystemClock.elapsedRealtime() < BOOT_WINDOW_MS) goHome();
    }

    @Override
    protected boolean onKeyEvent(KeyEvent e) {
        if (e.getKeyCode() != KeyEvent.KEYCODE_HOME) return false;
        if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) goHome();
        return true;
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

    private void goHome() {
        startActivity(new Intent(this, HomeActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
    }
}
