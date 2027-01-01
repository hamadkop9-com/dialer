package com.hamada.dialer;

import android.content.Intent;
import android.telecom.Call;
import android.telecom.CallAudioState;
import android.telecom.InCallService;

import java.util.List;

/**
 * The Telecom in-call service: the app's half of being the default dialer.
 *
 * It keeps the process alive for the whole call, opens the call screen for
 * every new call (incoming and outgoing) and tells the screen whenever the set
 * of calls changes, so nothing is left hanging on an old call.
 */
public class DialerInCallService extends InCallService {

    /** The call screen listens here so it never has to poll for changes. */
    interface Listener {
        void onCallsChanged();

        void onAudioStateChanged();

        void onServiceGone();
    }

    static DialerInCallService instance;

    private static Listener listener;

    static void setListener(Listener l) {
        listener = l;
    }

    static void clearListener(Listener l) {
        if (listener == l) {
            listener = null;
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
    }

    @Override
    public void onDestroy() {
        instance = null;
        Listener l = listener;
        if (l != null) {
            l.onServiceGone();
        }
        super.onDestroy();
    }

    @Override
    public void onCallAdded(Call call) {
        super.onCallAdded(call);
        if (rejectIfBlocked(call)) {
            notifyChanged();
            return;
        }
        primeAudioForCall();
        showCallScreen();
        notifyChanged();
    }

    /**
     * A number on the blocked list never rings: the call is rejected on the spot
     * and the call screen is not opened for it.
     */
    private boolean rejectIfBlocked(Call call) {
        try {
            int state = call.getState();
            if (state != Call.STATE_RINGING && state != Call.STATE_SIMULATED_RINGING) {
                return false;
            }
            String number = "";
            Call.Details details = call.getDetails();
            if (details != null && details.getHandle() != null) {
                String s = details.getHandle().getSchemeSpecificPart();
                if (s != null) {
                    number = s;
                }
            }
            if (number.isEmpty() || !Store.isBlocked(this, number)) {
                return false;
            }
            final Call ringing = call;
            new Thread(() -> {
                try {
                    ringing.reject(false, null);
                } catch (Exception ignored) {
                }
            }, "blocked-call").start();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Puts a fresh call on the earpiece, unmuted. Without an explicit route the
     * audio path can be left undefined on some devices, which is how the
     * ringback of an outgoing call ends up silent.
     *
     * A connected headset keeps its route; a later press on the speaker button
     * is never undone because this only runs when a call is added.
     */
    void primeAudioForCall() {
        try {
            setMuted(false);
        } catch (Exception ignored) {
        }
        try {
            CallAudioState state = getCallAudioState();
            int route = state == null ? CallAudioState.ROUTE_EARPIECE : state.getRoute();
            if (route != CallAudioState.ROUTE_BLUETOOTH
                    && route != CallAudioState.ROUTE_WIRED_HEADSET) {
                setAudioRoute(CallAudioState.ROUTE_EARPIECE);
            }
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onCallRemoved(Call call) {
        super.onCallRemoved(call);
        notifyChanged();
    }

    @Override
    public void onBringToForeground(boolean showDialing) {
        super.onBringToForeground(showDialing);
        showCallScreen();
    }

    @Override
    public void onCallAudioStateChanged(CallAudioState state) {
        super.onCallAudioStateChanged(state);
        Listener l = listener;
        if (l != null) {
            l.onAudioStateChanged();
        }
    }

    private void showCallScreen() {
        try {
            Intent i = new Intent(this, InCallActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_CLEAR_TOP
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(i);
        } catch (Exception ignored) {
            // Never let a failed launch take the ringing call down with it.
        }
    }

    private void notifyChanged() {
        Listener l = listener;
        if (l != null) {
            l.onCallsChanged();
        }
    }

    static List<Call> calls() {
        DialerInCallService svc = instance;
        return svc == null ? null : svc.getCalls();
    }
}
