package com.hamada.dialer;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.provider.CallLog;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.ContextCompat;

import java.util.List;
import java.util.Locale;

/**
 * Details for one number: who it is, the line it uses, every call we have for
 * it, and the four things you normally want to do with it.
 *
 * It is an overlay inside the activity's content area, painted from the same
 * {@link CallLogStore} the log and the home tab use.
 */
public class ContactDetailScreen {

    interface Closer {
        void close();
    }

    private final Context ctx;
    private final LinearLayout root;
    private final LinearLayout column;
    private final ScrollView scroll;
    private final TextView title;
    private final Closer closer;
    private final CallLogStore.Listener listener = rows -> onStoreChanged();
    private String number = "";
    private int renderedVersion = -1;

    public ContactDetailScreen(Context ctx, Closer closer) {
        this.ctx = ctx;
        this.closer = closer;

        root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        root.setVisibility(View.GONE);

        LinearLayout topBar = new LinearLayout(ctx);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(Ui.dp(ctx, 10), Ui.dp(ctx, 8), Ui.dp(ctx, 10), Ui.dp(ctx, 8));

        ImageView back = new ImageView(ctx);
        back.setImageDrawable(Glyphs.make(Glyphs.BACK, Ui.NEON));
        back.setLayoutParams(new LinearLayout.LayoutParams(
                Ui.dp(ctx, 34), Ui.dp(ctx, 34)));
        back.setBackground(Ui.round(ctx, Ui.CARD_INNER, Ui.alpha(Ui.NEON, 0x77), 17));
        back.setPadding(Ui.dp(ctx, 7), Ui.dp(ctx, 7), Ui.dp(ctx, 7), Ui.dp(ctx, 7));
        back.setOnClickListener(v -> {
            Fx.tick();
            hide();
        });

        title = Ui.label(ctx, "تفاصيل", 16, Ui.TEXT);
        title.setGravity(Gravity.RIGHT);
        title.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        title.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        title.setPadding(Ui.dp(ctx, 10), 0, 0, 0);

        topBar.addView(title);
        topBar.addView(back);
        root.addView(topBar);

        scroll = new ScrollView(ctx);
        scroll.setFillViewport(true);
        column = new LinearLayout(ctx);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(Ui.dp(ctx, 12), 0, Ui.dp(ctx, 12), Ui.dp(ctx, 24));
        scroll.addView(column, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT,
                ScrollView.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        CallLogStore.get().addListener(listener);
    }

    public View getView() {
        return root;
    }

    public boolean isShowing() {
        return root.getVisibility() == View.VISIBLE;
    }

    public void release() {
        CallLogStore.get().removeListener(listener);
    }

    /** Show the screen for one number (the header falls back to the number). */
    public void show(String number) {
        this.number = number == null ? "" : number.trim();
        renderedVersion = -1;
        root.setVisibility(View.VISIBLE);
        scroll.scrollTo(0, 0);
        rebuild();
    }

    public void hide() {
        root.setVisibility(View.GONE);
        if (closer != null) {
            closer.close();
        }
    }

    private void onStoreChanged() {
        if (root != null && root.getVisibility() == View.VISIBLE) {
            rebuild();
        }
    }

    private void rebuild() {
        int version = CallLogStore.get().version();
        if (version == renderedVersion && column.getChildCount() > 0) {
            return;
        }
        renderedVersion = version;
        column.removeAllViews();

        List<CallLogStore.Row> rows = CallLogStore.get().forNumber(number);
        String name = "";
        String sim = "";
        for (CallLogStore.Row row : rows) {
            if (name.isEmpty() && !row.name.isEmpty()) {
                name = row.name;
            }
            if (sim.isEmpty() && !row.sim.isEmpty()) {
                sim = row.sim;
            }
        }
        title.setText(TextUtils.isEmpty(name) ? "تفاصيل" : name);

        column.addView(header(name, sim));
        column.addView(actionBar());

        TextView caption = Ui.label(ctx, "مكالمات الرقم", 13, Ui.NEON);
        caption.setGravity(Gravity.RIGHT);
        caption.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        caption.setPadding(Ui.dp(ctx, 4), Ui.dp(ctx, 18), Ui.dp(ctx, 4), Ui.dp(ctx, 6));
        column.addView(caption);

        if (rows.isEmpty()) {
            TextView empty = Ui.label(ctx, "مفيش مكالمات مسجلة للرقم ده", 13, Ui.DIM);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, Ui.dp(ctx, 18), 0, Ui.dp(ctx, 18));
            column.addView(empty);
        } else {
            for (CallLogStore.Row row : rows) {
                column.addView(callRow(row));
            }
        }
    }

    private View header(String name, String sim) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackground(Ui.glow(ctx, Ui.CARD, Ui.NEON, 24, 1.2f));
        int p = Ui.dp(ctx, 18);
        card.setPadding(p, p, p, p);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(ctx, 6);
        card.setLayoutParams(lp);

        String initial = "؟";
        if (!TextUtils.isEmpty(name)) {
            initial = name.trim().substring(0, 1).toUpperCase(Locale.ROOT);
        }
        TextView avatar = Ui.label(ctx, initial, 26, Ui.NEON);
        avatar.setGravity(Gravity.CENTER);
        avatar.setBackground(Ui.glow(ctx, Ui.alpha(Ui.NEON, 0x1F), Ui.NEON, 36, 1.2f));
        avatar.setLayoutParams(new LinearLayout.LayoutParams(
                Ui.dp(ctx, 72), Ui.dp(ctx, 72)));

        TextView nameView = Ui.label(ctx,
                TextUtils.isEmpty(name) ? (number.isEmpty() ? "غير معروف" : number) : name,
                21, Ui.TEXT);
        nameView.setGravity(Gravity.CENTER);
        nameView.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        nameView.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        nameView.setPadding(0, Ui.dp(ctx, 12), 0, 0);

        TextView numberView = Ui.label(ctx, number, 14, Ui.DIM);
        numberView.setGravity(Gravity.CENTER);
        numberView.setTextDirection(View.TEXT_DIRECTION_LTR);
        numberView.setPadding(0, Ui.dp(ctx, 4), 0, 0);

        card.addView(avatar);
        card.addView(nameView);
        card.addView(numberView);

        if (!TextUtils.isEmpty(sim)) {
            TextView simView = Ui.label(ctx, "الشريحة: " + sim, 12, Ui.NEON);
            simView.setGravity(Gravity.CENTER);
            simView.setPadding(0, Ui.dp(ctx, 6), 0, 0);
            card.addView(simView);
        }
        return card;
    }

    private View actionBar() {
        LinearLayout bar = new LinearLayout(ctx);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(ctx, 12);
        bar.setLayoutParams(lp);

        final boolean favourite = Store.isFavourite(ctx, number);
        final boolean blocked = Store.isBlocked(ctx, number);

        bar.addView(action("اتصال", Ui.GREEN, () -> dial(number)));
        bar.addView(action("رسالة", Ui.NEON, () -> message(number)));
        bar.addView(action(favourite ? "مفضلة ✓" : "مفضلة", Ui.NEON, () -> {
            boolean added = Store.toggleFavourite(ctx, number);
            toast(added ? "اتضاف للمفضلة" : "اتشال من المفضلة");
            renderedVersion = -1;
            rebuild();
        }));
        bar.addView(action(blocked ? "محظور ✓" : "حظر", Ui.RED, () -> {
            boolean now = Store.toggleBlocked(ctx, number);
            toast(now ? "الرقم اتحظر — المكالمات الجاية منه هتترفض" : "اتشال الحظر عن الرقم");
            renderedVersion = -1;
            rebuild();
        }));
        return bar;
    }

    private View action(String label, int color, Runnable action) {
        TextView t = Ui.label(ctx, label, 12, color);
        t.setGravity(Gravity.CENTER);
        t.setBackground(Ui.glow(ctx, Ui.CARD_INNER, Ui.alpha(color, 0xAA), 16, 1f));
        t.setPadding(Ui.dp(ctx, 6), Ui.dp(ctx, 10), Ui.dp(ctx, 6), Ui.dp(ctx, 10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        int m = Ui.dp(ctx, 3);
        lp.setMargins(m, 0, m, 0);
        t.setLayoutParams(lp);
        t.setOnClickListener(v -> {
            Fx.tick();
            action.run();
        });
        return t;
    }

    private View callRow(final CallLogStore.Row row) {
        int color = CallLogScreen.colorFor(row.type);
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 12), Ui.dp(ctx, 12), Ui.dp(ctx, 12));
        card.setBackground(Ui.glow(ctx, Ui.CARD, color, 18, 1.1f));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, Ui.dp(ctx, 4), 0, Ui.dp(ctx, 4));
        card.setLayoutParams(lp);

        LinearLayout texts = new LinearLayout(ctx);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView kind = Ui.label(ctx, CallLogScreen.typeLabel(row.type), 15, color);
        kind.setGravity(Gravity.RIGHT);
        kind.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);

        String duration = row.duration > 0 ? " · " + duration(row.duration) : "";
        String sim = row.sim.isEmpty() ? "" : " · " + row.sim;
        TextView meta = Ui.label(ctx, row.date + " " + row.time + duration + sim, 11, Ui.DIM);
        meta.setGravity(Gravity.RIGHT);
        meta.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        meta.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        meta.setPadding(0, Ui.dp(ctx, 3), 0, 0);

        texts.addView(kind);
        texts.addView(meta);

        ImageView icon = new ImageView(ctx);
        icon.setImageDrawable(Glyphs.make(Glyphs.CALL, color));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                Ui.dp(ctx, 20), Ui.dp(ctx, 20));
        ilp.setMarginStart(Ui.dp(ctx, 10));
        icon.setLayoutParams(ilp);

        card.addView(texts);
        card.addView(icon);
        card.setOnClickListener(v -> {
            Fx.tick();
            dial(row.number);
        });
        return card;
    }

    private String duration(long seconds) {
        if (seconds < 60) {
            return seconds + " ثانية";
        }
        long minutes = seconds / 60;
        long rest = seconds % 60;
        return rest == 0 ? minutes + " دقيقة" : minutes + ":" + String.format(Locale.US, "%02d", rest);
    }

    private void dial(String target) {
        if (TextUtils.isEmpty(target)) {
            return;
        }
        boolean canCall = ContextCompat.checkSelfPermission(ctx, Manifest.permission.CALL_PHONE)
                == PackageManager.PERMISSION_GRANTED;
        try {
            Intent i = new Intent(canCall ? Intent.ACTION_CALL : Intent.ACTION_DIAL,
                    Uri.parse("tel:" + Uri.encode(target)));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
        } catch (Exception ignored) {
        }
    }

    private void message(String target) {
        if (TextUtils.isEmpty(target)) {
            return;
        }
        try {
            Intent i = new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(target)));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
        } catch (Exception ignored) {
        }
    }

    private void toast(String text) {
        Toast.makeText(ctx, text, Toast.LENGTH_SHORT).show();
    }
}
