package com.hamada.dialer;

import android.os.Bundle;
import android.telecom.Call;
import android.telecom.VideoProfile;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import java.util.List;

public class InCallActivity extends AppCompatActivity {

    private TextView whoView;
    private TextView stateView;
    private TextView answerView;
    private Call call;
    private Call.Callback callback;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        root.setGravity(Gravity.CENTER);
        int p = Ui.dp(this, 24);
        root.setPadding(p, p, p, p);

        whoView = Ui.label(this, "", 26, Ui.TEXT);
        whoView.setGravity(Gravity.CENTER);
        root.addView(whoView);

        stateView = Ui.label(this, "", 14, Ui.NEON);
        stateView.setGravity(Gravity.CENTER);
        stateView.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 32));
        root.addView(stateView);

        int btnH = Ui.dp(this, 14);
        LinearLayout.LayoutParams full = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);

        answerView = Ui.button(this, "رد", 18, Ui.BG, Ui.GREEN, 0);
        answerView.setPadding(0, btnH, 0, btnH);
        answerView.setLayoutParams(full);
        answerView.setOnClickListener(v -> answer());
        root.addView(answerView);

        LinearLayout.LayoutParams hangLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        hangLp.setMargins(0, Ui.dp(this, 12), 0, 0);
        TextView hang = Ui.button(this, "إنهاء", 18, Ui.TEXT, Ui.RED, 0);
        hang.setPadding(0, btnH, 0, btnH);
        hang.setLayoutParams(hangLp);
        hang.setOnClickListener(v -> hangup());
        root.addView(hang);

        setContentView(root);

        if (DialerInCallService.instance == null) {
            root.postDelayed(this::pickCall, 500);
        } else {
            pickCall();
        }
    }

    private void pickCall() {
        DialerInCallService svc = DialerInCallService.instance;
        if (svc == null) {
            stateView.setText("مفيش مكالمة");
            return;
        }
        List<Call> calls = svc.getCalls();
        if (calls == null || calls.isEmpty()) {
            stateView.setText("مفيش مكالمة");
            finish();
            return;
        }
        call = calls.get(0);
        callback = new Call.Callback() {
            @Override
            public void onStateChanged(Call c, int state) {
                runOnUiThread(InCallActivity.this::update);
            }
        };
        call.registerCallback(callback);
        update();
    }

    private void update() {
        if (call == null) {
            return;
        }
        Call.Details d = call.getDetails();
        String num = "";
        if (d != null && d.getHandle() != null) {
            num = d.getHandle().getSchemeSpecificPart();
        }
        whoView.setText(num == null || num.isEmpty() ? "مكالمة" : num);

        int state = d != null ? d.getState() : Call.STATE_NEW;
        if (state == Call.STATE_RINGING) {
            stateView.setText("مكالمة جاية");
            answerView.setVisibility(View.VISIBLE);
        } else if (state == Call.STATE_ACTIVE) {
            stateView.setText("جاري الكلام");
            answerView.setVisibility(View.GONE);
        } else if (state == Call.STATE_DIALING || state == Call.STATE_CONNECTING) {
            stateView.setText("بيتصل...");
            answerView.setVisibility(View.GONE);
        } else if (state == Call.STATE_DISCONNECTED) {
            finish();
        } else {
            stateView.setText("...");
            answerView.setVisibility(View.GONE);
        }
    }

    private void answer() {
        try {
            if (call != null) {
                call.answer(VideoProfile.STATE_AUDIO_ONLY);
            }
        } catch (Exception ignored) {
        }
    }

    private void hangup() {
        try {
            if (call != null) {
                call.disconnect();
            }
        } catch (Exception ignored) {
        }
        finish();
    }

    @Override
    protected void onDestroy() {
        if (call != null && callback != null) {
            try {
                call.unregisterCallback(callback);
            } catch (Exception ignored) {
            }
        }
        super.onDestroy();
    }
}
