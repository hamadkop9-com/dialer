package com.hamada.dialer;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

public class KeypadScreen {

    private final Context ctx;
    private final LinearLayout root;
    private final TextView display;
    private final TextView hint;
    private final StringBuilder typed = new StringBuilder();

    public KeypadScreen(Context ctx) {
        this.ctx = ctx;
        root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        int p = Ui.dp(ctx, 12);
        root.setPadding(p, p, p, p);

        LinearLayout displayCard = new LinearLayout(ctx);
        displayCard.setOrientation(LinearLayout.VERTICAL);
        displayCard.setGravity(Gravity.CENTER);
        displayCard.setBackground(Ui.round(ctx, Ui.CARD, Ui.NEON, 20));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        dlp.setMargins(0, Ui.dp(ctx, 4), 0, Ui.dp(ctx, 12));
        displayCard.setLayoutParams(dlp);

        display = Ui.label(ctx, "", 34, Ui.TEXT);
        display.setGravity(Gravity.CENTER);
        display.setSingleLine(true);
        display.setEllipsize(TextUtils.TruncateAt.START);

        hint = Ui.label(ctx, "اكتب رقم", 12, Ui.DIM);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, Ui.dp(ctx, 6), 0, 0);

        displayCard.addView(display);
        displayCard.addView(hint);
        root.addView(displayCard);

        String[][] keys = {
                {"1", ""}, {"2", "ABC"}, {"3", "DEF"},
                {"4", "GHI"}, {"5", "JKL"}, {"6", "MNO"},
                {"7", "PQRS"}, {"8", "TUV"}, {"9", "WXYZ"},
                {"*", ""}, {"0", "+"}, {"#", ""}
        };

        // The grid reads 1-2-3 from left to right even though the screen is RTL:
        // each row is pinned to LTR so the digits are not mirrored, while the
        // rest of the keypad (display card, bottom row) keeps the screen direction.
        for (int r = 0; r < 4; r++) {
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            for (int c = 0; c < 3; c++) {
                row.addView(keyCell(keys[r * 3 + c][0], keys[r * 3 + c][1]));
            }
            root.addView(row);
        }

        LinearLayout bottom = new LinearLayout(ctx);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setPadding(0, Ui.dp(ctx, 12), 0, 0);

        TextView back = Ui.button(ctx, "⌫", 20, Ui.TEXT, Ui.CARD, Ui.NEON);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        blp.setMargins(0, 0, Ui.dp(ctx, 10), 0);
        back.setLayoutParams(blp);
        back.setOnClickListener(v -> {
            Fx.tick();
            backspace();
        });

        TextView call = Ui.button(ctx, "اتصال", 18, Ui.BG, Ui.GREEN, 0);
        call.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 2f));
        call.setOnClickListener(v -> {
            Fx.tick();
            placeCall();
        });

        bottom.addView(back);
        bottom.addView(call);
        root.addView(bottom);
    }

    private View keyCell(String digit, String sub) {
        LinearLayout cell = new LinearLayout(ctx);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER);
        cell.setBackground(Ui.touchable(ctx, Ui.CARD, Ui.NEON, 22));
        cell.setPadding(0, Ui.dp(ctx, 16), 0, Ui.dp(ctx, 16));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        int m = Ui.dp(ctx, 6);
        lp.setMargins(m, m, m, m);
        cell.setLayoutParams(lp);

        TextView d = Ui.label(ctx, digit, 27, Ui.TEXT);
        d.setGravity(Gravity.CENTER);
        TextView s = Ui.label(ctx, sub, 9, Ui.NEON);
        s.setGravity(Gravity.CENTER);

        cell.addView(d);
        cell.addView(s);
        cell.setOnClickListener(v -> {
            if (digit.length() > 0) {
                Fx.digit(digit.charAt(0));
            }
            append(digit);
        });
        return cell;
    }

    public View getView() {
        return root;
    }

    public void setNumber(String number) {
        typed.setLength(0);
        if (number != null) {
            typed.append(number);
        }
        refresh();
    }

    private void append(String d) {
        if (typed.length() >= 20) {
            return;
        }
        typed.append(d);
        refresh();
    }

    private void backspace() {
        if (typed.length() > 0) {
            typed.deleteCharAt(typed.length() - 1);
        }
        refresh();
    }

    private void refresh() {
        display.setText(typed.toString());
        hint.setText(typed.length() == 0 ? "اكتب رقم" : "");
    }

    private void placeCall() {
        String num = typed.toString().trim();
        if (num.isEmpty()) {
            hint.setText("اكتب رقم الأول");
            return;
        }
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.CALL_PHONE)
                != PackageManager.PERMISSION_GRANTED) {
            hint.setText("محتاج صلاحية إجراء المكالمات");
            return;
        }
        try {
            Intent i = new Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(num)));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
        } catch (Exception e) {
            hint.setText("مش قادر أطلب: " + e.getMessage());
        }
    }
}
