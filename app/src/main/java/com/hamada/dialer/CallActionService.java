package com.hamada.dialer;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;
import android.telecom.Call;
import android.util.Log;

import java.util.List;

/**
 * Answers or rejects the ringing call from the heads-up notification.
 *
 * Telecom work runs on its own thread, like every other call mutation in the
 * app, so the notification action answers instantly and never blocks.
 */
public class CallActionService extends Service {

    static final String ACTION_ANSWER = "com.hamada.dialer.action.ANSWER";
    static final String ACTION_REJECT = "com.hamada.dialer.action.REJECT";

    private static final String TAG = "CallAction";

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        final String action = intent == null ? null : intent.getAction();
        new Thread(() -> {
            List<Call> calls = DialerInCallService.calls();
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
                if (state != Call.STATE_RINGING && state != Call.STATE_SIMULATED_RINGING) {
                    continue;
                }
                try {
                    if (ACTION_ANSWER.equals(action)) {
                        call.answer(0);
                        Log.d(TAG, "answered from the notification");
                    } else if (ACTION_REJECT.equals(action)) {
                        DialerInCallService.markRejected(call);
                        call.reject(false, null);
                        Log.d(TAG, "rejected from the notification");
                    }
                } catch (Exception e) {
                    Log.d(TAG, "call action failed: " + e);
                }
                return;
            }
        }, "call-action").start();
        stopSelf(startId);
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
