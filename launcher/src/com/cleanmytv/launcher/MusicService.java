package com.cleanmytv.launcher;

import android.content.ComponentName;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.PowerManager;
import android.service.notification.NotificationListenerService;

import java.util.List;

/**
 * Keeps the screensaver away while Spotify is playing.
 *
 * Android only tells notification listeners what other apps are playing, so this is one. The
 * manifest filters out every kind of notification, so it isn't sent any.
 */
public final class MusicService extends NotificationListenerService
        implements MediaSessionManager.OnActiveSessionsChangedListener {
    private static final String SPOTIFY = "com.spotify.tv.android";

    private final MediaController.Callback changed = new MediaController.Callback() {
        @Override
        public void onPlaybackStateChanged(PlaybackState state) {
            update();
        }

        @Override
        public void onSessionDestroyed() {
            update();
        }
    };
    private MediaSessionManager sessions;
    private PowerManager.WakeLock awake;
    private MediaController spotify;

    // Nothing but the old screen locks works from a service with no window
    @SuppressWarnings("deprecation")
    @Override
    public void onCreate() {
        super.onCreate();
        sessions = getSystemService(MediaSessionManager.class);
        // ON_AFTER_RELEASE restarts the idle countdown when the music stops, so the screensaver
        // doesn't come on the moment you pause
        awake = getSystemService(PowerManager.class).newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ON_AFTER_RELEASE,
                "CleanMyTV:music");
        awake.setReferenceCounted(false);
    }

    @Override
    public void onListenerConnected() {
        ComponentName me = new ComponentName(this, MusicService.class);
        sessions.removeOnActiveSessionsChangedListener(this);
        sessions.addOnActiveSessionsChangedListener(this, me);
        onActiveSessionsChanged(sessions.getActiveSessions(me));
    }

    @Override
    public void onListenerDisconnected() {
        stop();
    }

    @Override
    public void onDestroy() {
        stop();
        super.onDestroy();
    }

    @Override
    public void onActiveSessionsChanged(List<MediaController> active) {
        follow(null);
        if (active != null) {
            for (MediaController c : active) {
                if (SPOTIFY.equals(c.getPackageName())) {
                    follow(c);
                    break;
                }
            }
        }
        update();
    }

    private void follow(MediaController c) {
        if (spotify != null) spotify.unregisterCallback(changed);
        spotify = c;
        if (c != null) c.registerCallback(changed);
    }

    private void update() {
        PlaybackState s = spotify == null ? null : spotify.getPlaybackState();
        boolean playing = s != null && (s.getState() == PlaybackState.STATE_PLAYING
                || s.getState() == PlaybackState.STATE_BUFFERING);
        if (playing == awake.isHeld()) return;
        if (playing) awake.acquire();
        else awake.release();
    }

    private void stop() {
        sessions.removeOnActiveSessionsChangedListener(this);
        follow(null);
        update();
    }
}
