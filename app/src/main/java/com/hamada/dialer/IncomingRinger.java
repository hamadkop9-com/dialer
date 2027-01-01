package com.hamada.dialer;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.util.Log;

/**
 * Rings and vibrates for an incoming call.
 *
 * The manifest declares android.telecom.IN_CALL_SERVICE_RINGING, which tells
 * Telecom that this in-call service shows and rings for its own incoming calls.
 * With that flag the system stays quiet, so the ringtone is ours to play: the
 * user's default ringtone on the ring stream, looping, plus the usual vibration
 * pattern, stopped the moment the call stops ringing.
 *
 * The ringer mode is respected: silent means nothing, vibrate means vibration
 * only, normal means the ringtone (and vibration as well, like the system does).
 */
final class IncomingRinger {

    private static final String TAG = "IncomingRinger";

    /** Vibrate one second, rest one second, repeat. */
    private static final long[] PATTERN = {0, 1000, 1000};

    private static Ringtone ringtone;
    private static Vibrator vibrator;
    private static boolean ringing = false;

    private IncomingRinger() {
    }

    static synchronized void start(Context context) {
        if (context == null || ringing) {
            return;
        }
        ringing = true;
        Context app = context.getApplicationContext();
        AudioManager am = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
        int mode = am == null ? AudioManager.RINGER_MODE_NORMAL : am.getRingerMode();
        Log.d(TAG, "start, ringer mode=" + mode
                + " ring volume=" + (am == null ? -1 : am.getStreamVolume(AudioManager.STREAM_RING))
                + "/" + (am == null ? -1 : am.getStreamMaxVolume(AudioManager.STREAM_RING)));
        if (mode == AudioManager.RINGER_MODE_SILENT) {
            // Silent is silent: no sound, no vibration.
            return;
        }
        if (mode == AudioManager.RINGER_MODE_NORMAL) {
            playRingtone(app);
        }
        vibrate(app);
    }

    static synchronized void stop() {
        ringing = false;
        Ringtone r = ringtone;
        ringtone = null;
        if (r != null) {
            try {
                if (r.isPlaying()) {
                    r.stop();
                }
            } catch (Exception ignored) {
            }
        }
        Vibrator v = vibrator;
        vibrator = null;
        if (v != null) {
            try {
                v.cancel();
            } catch (Exception ignored) {
            }
        }
    }

    static boolean isRinging() {
        return ringing;
    }

    // ---- pieces -------------------------------------------------------------

    private static void playRingtone(Context app) {
        try {
            Uri uri = RingtoneManager.getActualDefaultRingtoneUri(app,
                    RingtoneManager.TYPE_RINGTONE);
            if (uri == null) {
                uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
            }
            if (uri == null) {
                Log.d(TAG, "no default ringtone uri");
                return;
            }
            Ringtone r = RingtoneManager.getRingtone(app, uri);
            if (r == null) {
                Log.d(TAG, "no ringtone object for " + uri);
                return;
            }
            AudioAttributes attrs = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build();
            r.setAudioAttributes(attrs);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                r.setLooping(true);
            }
            r.play();
            ringtone = r;
            Log.d(TAG, "ringing with " + uri);
        } catch (Throwable t) {
            Log.d(TAG, "ringtone failed: " + t);
        }
    }

    private static void vibrate(Context app) {
        try {
            Vibrator v = null;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                VibratorManager vm =
                        (VibratorManager) app.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
                if (vm != null) {
                    v = vm.getDefaultVibrator();
                }
            } else {
                v = (Vibrator) app.getSystemService(Context.VIBRATOR_SERVICE);
            }
            if (v == null || !v.hasVibrator()) {
                return;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                v.vibrate(VibrationEffect.createWaveform(PATTERN, 0));
            } else {
                v.vibrate(PATTERN, 0);
            }
            vibrator = v;
        } catch (Throwable t) {
            Log.d(TAG, "vibrate failed: " + t);
        }
    }
}
