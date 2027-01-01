package com.hamada.dialer;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.telecom.PhoneAccountHandle;
import android.telecom.TelecomManager;
import android.text.TextUtils;

import androidx.core.content.ContextCompat;

import java.util.List;

/**
 * One call path for the whole app.
 *
 * The keypad, the call log, the home card, the details screen, the favourites
 * and the missed-call call-back all place their call through here, so they can
 * never drift apart: same intent, same flags, same SIM handling. It also frees
 * the app's tone generator first, because a tone of ours must never be playing
 * when the call audio path comes up (that is how the network ringback of an
 * outgoing call ends up silent).
 */
final class Calls {

    /** The line picked on the keypad, shared with every other screen. */
    private static volatile PhoneAccountHandle chosenAccount;

    private Calls() {
    }

    static void setChosenAccount(PhoneAccountHandle handle) {
        chosenAccount = handle;
    }

    static void place(Context context, String number) {
        if (context == null || TextUtils.isEmpty(number)) {
            return;
        }
        // Never a tone of ours while the call goes up.
        Fx.release();

        final Context app = context.getApplicationContext();
        boolean canCall = ContextCompat.checkSelfPermission(app, Manifest.permission.CALL_PHONE)
                == PackageManager.PERMISSION_GRANTED;
        if (!canCall) {
            open(app, Intent.ACTION_DIAL, number);
            return;
        }
        PhoneAccountHandle handle = accountToUse(app);
        if (handle != null) {
            try {
                TelecomManager tm =
                        (TelecomManager) app.getSystemService(Context.TELECOM_SERVICE);
                if (tm != null) {
                    Bundle extras = new Bundle();
                    extras.putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, handle);
                    tm.placeCall(Uri.parse("tel:" + Uri.encode(number)), extras);
                    return;
                }
            } catch (Exception ignored) {
                // fall through to the plain intent
            }
        }
        open(app, Intent.ACTION_CALL, number);
    }

    /**
     * The line to dial on: the one picked on the keypad, or the only line. Null
     * on a single-line phone, and then the system decides, exactly as the keypad
     * always did.
     */
    private static PhoneAccountHandle accountToUse(Context app) {
        try {
            TelecomManager tm = (TelecomManager) app.getSystemService(Context.TELECOM_SERVICE);
            if (tm == null) {
                return null;
            }
            List<PhoneAccountHandle> accounts = tm.getCallCapablePhoneAccounts();
            if (accounts == null || accounts.size() < 2) {
                return null;
            }
            PhoneAccountHandle chosen = chosenAccount;
            if (chosen != null && accounts.contains(chosen)) {
                return chosen;
            }
            return accounts.get(0);
        } catch (Exception e) {
            return null;
        }
    }

    private static void open(Context app, String action, String number) {
        try {
            Intent i = new Intent(action, Uri.parse("tel:" + Uri.encode(number)));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            app.startActivity(i);
        } catch (Exception ignored) {
        }
    }
}
