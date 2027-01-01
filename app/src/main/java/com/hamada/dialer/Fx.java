package com.hamada.dialer;

import android.media.AudioManager;
import android.media.ToneGenerator;

final class Fx {

    private static ToneGenerator tg;

    private Fx() {
    }

    // UI feedback only, and on the system stream: the app must never hold a
    // music track open while a call is up, or the call audio path can suffer.
    private static ToneGenerator tone() {
        if (tg == null) {
            try {
                tg = new ToneGenerator(AudioManager.STREAM_SYSTEM, 60);
            } catch (Exception e) {
                tg = null;
            }
        }
        return tg;
    }

    static void tick() {
        ToneGenerator t = tone();
        if (t != null) {
            try {
                t.startTone(ToneGenerator.TONE_PROP_BEEP, 40);
            } catch (Exception ignored) {
            }
        }
    }

    static void digit(char d) {
        ToneGenerator t = tone();
        if (t == null) {
            return;
        }
        int tone;
        switch (d) {
            case '0': tone = ToneGenerator.TONE_DTMF_0; break;
            case '1': tone = ToneGenerator.TONE_DTMF_1; break;
            case '2': tone = ToneGenerator.TONE_DTMF_2; break;
            case '3': tone = ToneGenerator.TONE_DTMF_3; break;
            case '4': tone = ToneGenerator.TONE_DTMF_4; break;
            case '5': tone = ToneGenerator.TONE_DTMF_5; break;
            case '6': tone = ToneGenerator.TONE_DTMF_6; break;
            case '7': tone = ToneGenerator.TONE_DTMF_7; break;
            case '8': tone = ToneGenerator.TONE_DTMF_8; break;
            case '9': tone = ToneGenerator.TONE_DTMF_9; break;
            case '*': tone = ToneGenerator.TONE_DTMF_S; break;
            case '#': tone = ToneGenerator.TONE_DTMF_P; break;
            default: tone = ToneGenerator.TONE_PROP_BEEP;
        }
        try {
            t.startTone(tone, 120);
        } catch (Exception ignored) {
        }
    }

    static void release() {
        if (tg != null) {
            try {
                tg.release();
            } catch (Exception ignored) {
            }
            tg = null;
        }
    }
}
