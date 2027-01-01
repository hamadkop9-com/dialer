package com.hamada.dialer;

import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.telecom.Call;
import android.telecom.CallAudioState;
import android.telecom.InCallService;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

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

    private final Handler main = new Handler(Looper.getMainLooper());
    /** True while the heads-up for the ringing call is on screen. */
    private boolean headsUpPosted = false;

    private static Listener listener;

    // Identity sets: a Call is tracked by the object Telecom handed us.
    private final Set<Call> ringingCalls =
            Collections.newSetFromMap(new IdentityHashMap<Call, Boolean>());
    private final Set<Call> answeredCalls =
            Collections.newSetFromMap(new IdentityHashMap<Call, Boolean>());
    private final Set<Call> rejectedCalls =
            Collections.newSetFromMap(new IdentityHashMap<Call, Boolean>());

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
        stopRinging();
        IncomingCallNotifier.cancel(this);
        CallOverlay.get().callEnded();
        Listener l = listener;
        if (l != null) {
            l.onServiceGone();
        }
        super.onDestroy();
    }

    @Override
    public void onCallAdded(Call call) {
        super.onCallAdded(call);
        watch(call);
        if (rejectIfBlocked(call)) {
            notifyChanged();
            return;
        }
        // Free our own tone generator before anything is played.
        Fx.release();
        int state = Call.STATE_NEW;
        try {
            state = call.getState();
        } catch (Exception ignored) {
        }
        if (state == Call.STATE_RINGING || state == Call.STATE_SIMULATED_RINGING) {
            // An incoming call rings: the system does not ring for us (the
            // manifest declares IN_CALL_SERVICE_RINGING), so we do it here.
            // Touching the audio route now would send the ringtone to the
            // earpiece and make it inaudible.
            startRinging();
            ringOrNotify(call);
        } else {
            primeAudioForCall();
            showCallScreen();
        }
        notifyChanged();
    }

    /**
     * A ringing call: the whole screen when the phone is locked or the display
     * is off, a heads-up with «رد» and «رفض» when the user is in another app.
     */
    private void ringOrNotify(Call call) {
        if (screenAwakeAndUnlocked()) {
            headsUpPosted = true;
            IncomingCallNotifier.show(this, callerName(call), numberOf(call));
        } else {
            headsUpPosted = false;
            showCallScreen();
        }
    }

    private boolean screenAwakeAndUnlocked() {
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            KeyguardManager km = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
            boolean awake = pm == null || pm.isInteractive();
            boolean locked = km != null && km.isKeyguardLocked();
            return awake && !locked;
        } catch (Exception e) {
            return false;
        }
    }

    private static String callerName(Call call) {
        try {
            Call.Details details = call.getDetails();
            if (details != null) {
                String name = details.getCallerDisplayName();
                if (name != null && !name.trim().isEmpty()) {
                    return name.trim();
                }
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    /** Ends the live call, from the floating window. */
    static void hangupActive() {
        List<Call> calls = calls();
        if (calls == null) {
            return;
        }
        for (Call call : calls) {
            int state;
            try {
                state = call.getState();
            } catch (Exception e) {
                continue;
            }
            if (state == Call.STATE_DISCONNECTED || state == Call.STATE_DISCONNECTING) {
                continue;
            }
            new Thread(() -> {
                try {
                    call.disconnect();
                } catch (Exception ignored) {
                }
            }, "overlay-hangup").start();
            return;
        }
    }

    private void startRinging() {
        try {
            IncomingRinger.start(this);
        } catch (Throwable t) {
            // Never let the ringer take the call down with it.
        }
    }

    private void stopRinging() {
        try {
            IncomingRinger.stop();
        } catch (Throwable t) {
        }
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
            rejectedCalls.add(call);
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

    /** The first prime of a call: earpiece, unmuted. */
    void primeAudioForCall() {
        primeAudio(false);
    }

    /**
     * Puts a call on the earpiece and unmuted. Without an explicit route the
     * audio path can be left undefined on some devices, which is how the
     * ringback of an outgoing call ends up silent.
     *
     * A connected headset keeps its route, so a headset is never pulled back to
     * the earpiece. {@code force} re-asserts the earpiece even when Telecom
     * already reports it: some phones accept the route this early and drop it
     * again when the call really starts, and the ringback then stays silent.
     */
    void primeAudio(boolean force) {
        try {
            setMuted(false);
        } catch (Exception ignored) {
        }
        try {
            CallAudioState state = getCallAudioState();
            int route = state == null ? CallAudioState.ROUTE_EARPIECE : state.getRoute();
            boolean headset = route == CallAudioState.ROUTE_BLUETOOTH
                    || route == CallAudioState.ROUTE_WIRED_HEADSET;
            if (!headset && (force || route != CallAudioState.ROUTE_EARPIECE)) {
                setAudioRoute(CallAudioState.ROUTE_EARPIECE);
            }
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onCallRemoved(Call call) {
        super.onCallRemoved(call);
        ringingCalls.remove(call);
        answeredCalls.remove(call);
        rejectedCalls.remove(call);
        if (ringingCalls.isEmpty()) {
            stopRinging();
            IncomingCallNotifier.cancel(this);
        }
        if (getCalls() == null || getCalls().isEmpty()) {
            CallOverlay.get().callEnded();
        }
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

    /**
     * Follows a call so a ringing call that ends without being answered can be
     * reported as missed. A call the user rejected on purpose is not "missed".
     */
    private void watch(final Call call) {
        try {
            call.registerCallback(new Call.Callback() {
                @Override
                public void onStateChanged(Call c, int state) {
                    if (state == Call.STATE_RINGING || state == Call.STATE_SIMULATED_RINGING) {
                        ringingCalls.add(c);
                        main.post(() -> {
                            startRinging();
                            ringOrNotify(c);
                        });
                    } else if (state == Call.STATE_ACTIVE) {
                        answeredCalls.add(c);
                        // Answered: the ringtone and the heads-up stop at once,
                        // the call moves to the earpiece, and the small floating
                        // window takes over whenever the call screen is not in
                        // front.
                        main.post(() -> {
                            stopRinging();
                            IncomingCallNotifier.cancel(DialerInCallService.this);
                            primeAudioForCall();
                            if (headsUpPosted) {
                                headsUpPosted = false;
                                showCallScreen();
                            }
                            CallOverlay.get().callStarted(DialerInCallService.this,
                                    callerName(c), numberOf(c),
                                    DialerInCallService::hangupActive);
                        });
                    } else if (state == Call.STATE_DISCONNECTED) {
                        main.post(() -> {
                            stopRinging();
                            IncomingCallNotifier.cancel(DialerInCallService.this);
                            CallOverlay.get().callEnded();
                        });
                        boolean missed = ringingCalls.contains(c)
                                && !answeredCalls.contains(c)
                                && !rejectedCalls.contains(c);
                        ringingCalls.remove(c);
                        answeredCalls.remove(c);
                        rejectedCalls.remove(c);
                        if (missed) {
                            MissedCalls.recordAsync(DialerInCallService.this, numberOf(c));
                        }
                    }
                }
            });
        } catch (Exception ignored) {
        }
    }

    /** Marks a call the user rejected by hand, so it is not reported as missed. */
    static void markRejected(Call call) {
        DialerInCallService svc = instance;
        if (svc != null && call != null) {
            svc.rejectedCalls.add(call);
        }
    }

    private static String numberOf(Call call) {
        try {
            Call.Details details = call.getDetails();
            if (details != null && details.getHandle() != null) {
                String s = details.getHandle().getSchemeSpecificPart();
                if (s != null) {
                    return s;
                }
            }
        } catch (Exception ignored) {
        }
        return "";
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
