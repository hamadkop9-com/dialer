package com.hamada.dialer;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.provider.CallLog;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * The home tab: one card for the latest call, today's calls, and the favourites.
 *
 * Everything comes from the in-memory {@link CallLogStore}, so the tab paints
 * from the cache the moment it is opened and only re-renders when the data
 * actually changed.
 */
public class HomeScreen {

    interface Opener {
        void openNumber(String number);

        void openLog();
    }

    private final Context ctx;
    private final LinearLayout root;
    private final LinearLayout column;
    private final EditText search;
    private final Opener opener;
    private final CallLogStore.Listener listener = rows -> render();
    private int renderedVersion = -1;
    private String query = "";

    public HomeScreen(Context ctx, Opener opener) {
        this.ctx = ctx;
        this.opener = opener;

        root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        int p = Ui.dp(ctx, 12);
        root.setPadding(p, p, p, 0);

        search = new EditText(ctx);
        search.setHint("ابحث بالاسم أو الرقم");
        search.setHintTextColor(Ui.DIM);
        search.setTextColor(Ui.TEXT);
        search.setTextSize(14);
        search.setSingleLine(true);
        search.setBackground(Ui.glow(ctx, Ui.CARD_INNER, Ui.alpha(Ui.NEON, 0x88), 14, 1f));
        search.setPadding(Ui.dp(ctx, 14), Ui.dp(ctx, 8), Ui.dp(ctx, 14), Ui.dp(ctx, 8));
        search.setGravity(Gravity.RIGHT);
        search.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
                query = s == null ? "" : s.toString().trim().toLowerCase(Locale.ROOT);
                renderedVersion = -1;
                rebuild();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
        LinearLayout.LayoutParams searchLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        searchLp.bottomMargin = Ui.dp(ctx, 8);
        root.addView(search, searchLp);

        ScrollView scroll = new ScrollView(ctx);
        scroll.setFillViewport(true);
        column = new LinearLayout(ctx);
        column.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(column, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT,
                ScrollView.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        CallLogStore.get().addListener(listener);
        rebuild();
    }

    public View getView() {
        return root;
    }

    /** Called when the tab is shown: paint from the cache, refresh behind it. */
    public void show() {
        rebuild();
        CallLogStore.get().refresh(ctx);
    }

    public void release() {
        CallLogStore.get().removeListener(listener);
    }

    private void render() {
        rebuild();
    }

    private void rebuild() {
        int version = CallLogStore.get().version();
        if (version == renderedVersion && column.getChildCount() > 0) {
            return;
        }
        renderedVersion = version;
        column.removeAllViews();

        List<CallLogStore.Row> all = CallLogStore.get().snapshot();
        List<CallLogStore.Row> matching = new ArrayList<>();
        for (CallLogStore.Row row : all) {
            if (matches(row)) {
                matching.add(row);
            }
        }

        if (!CallLogStore.get().isLoaded() && all.isEmpty()) {
            column.addView(note("بقرأ السجل..."));
            return;
        }

        if (!matching.isEmpty()) {
            addLatestCard(matching.get(0));
        } else if (all.isEmpty()) {
            column.addView(note("مفيش مكالمات لسه"));
        } else {
            column.addView(note("مفيش نتايج للبحث"));
        }

        String today = new SimpleDateFormat("dd/MM/yyyy", Locale.US).format(new Date());
        List<CallLogStore.Row> todayRows = new ArrayList<>();
        for (CallLogStore.Row row : matching) {
            if (today.equals(row.date)) {
                todayRows.add(row);
            }
            if (todayRows.size() >= 20) {
                break;
            }
        }
        if (!todayRows.isEmpty()) {
            column.addView(sectionTitle("مكالمات النهاردة"));
            for (CallLogStore.Row row : todayRows) {
                column.addView(compactRow(row));
            }
        }

        List<String[]> favourites = Store.favourites(ctx);
        if (!favourites.isEmpty()) {
            List<String[]> shownFavourites = new ArrayList<>();
            for (String[] favourite : favourites) {
                String number = favourite[1];
                String digits = KeypadScreen.digitsOf(number);
                if (query.isEmpty() || digits.contains(query)
                        || nameFor(digits).toLowerCase(Locale.ROOT).contains(query)) {
                    shownFavourites.add(favourite);
                }
            }
            if (!shownFavourites.isEmpty()) {
                column.addView(sectionTitle("المفضلة"));
                for (String[] favourite : shownFavourites) {
                    String digits = KeypadScreen.digitsOf(favourite[1]);
                    String name = nameFor(digits);
                    column.addView(simpleRow(TextUtils.isEmpty(name) ? favourite[1] : name,
                            favourite[1], Ui.NEON, favourite[1]));
                }
            }
        }
        column.addView(spacer(Ui.dp(ctx, 12)));
    }

    // ---- pieces -------------------------------------------------------------

    private boolean matches(CallLogStore.Row row) {
        if (query.isEmpty()) {
            return true;
        }
        return row.name.toLowerCase(Locale.ROOT).contains(query)
                || row.digits.contains(query)
                || row.number.contains(query);
    }

    private String nameFor(String digits) {
        for (CallLogStore.Row row : CallLogStore.get().snapshot()) {
            if (row.digits.equals(digits) && !row.name.isEmpty()) {
                return row.name;
            }
        }
        return "";
    }

    private View spacer(int height) {
        View v = new View(ctx);
        v.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, height));
        return v;
    }

    private TextView note(String text) {
        TextView t = Ui.label(ctx, text, 13, Ui.DIM);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, Ui.dp(ctx, 24), 0, Ui.dp(ctx, 24));
        return t;
    }

    private TextView sectionTitle(String text) {
        TextView t = Ui.label(ctx, text, 13, Ui.NEON);
        t.setGravity(Gravity.RIGHT);
        t.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        t.setPadding(Ui.dp(ctx, 4), Ui.dp(ctx, 14), Ui.dp(ctx, 4), Ui.dp(ctx, 6));
        return t;
    }

    private void addLatestCard(final CallLogStore.Row row) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Ui.glow(ctx, Ui.CARD, Ui.NEON, 22, 1.2f));
        int p = Ui.dp(ctx, 16);
        card.setPadding(p, p, p, p);
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        cardLp.topMargin = Ui.dp(ctx, 6);
        card.setLayoutParams(cardLp);

        TextView caption = Ui.label(ctx, "آخر مكالمة", 11, Ui.DIM);
        caption.setGravity(Gravity.RIGHT);
        caption.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);

        TextView name = Ui.label(ctx, TextUtils.isEmpty(row.name) ? row.number : row.name, 22, Ui.TEXT);
        name.setGravity(Gravity.RIGHT);
        name.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        name.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setPadding(0, Ui.dp(ctx, 4), 0, 0);

        String sim = TextUtils.isEmpty(row.sim) ? "" : " · " + row.sim;
        TextView meta = Ui.label(ctx, CallLogScreen.typeLabel(row.type) + " · "
                + row.date + " " + row.time + sim, 12, Ui.DIM);
        meta.setGravity(Gravity.RIGHT);
        meta.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        meta.setPadding(0, Ui.dp(ctx, 4), 0, 0);

        LinearLayout buttons = new LinearLayout(ctx);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setPadding(0, Ui.dp(ctx, 14), 0, 0);
        buttons.addView(pill("اتصال", Ui.GREEN, () -> call(row.number)));
        buttons.addView(pill("رسالة", Ui.NEON, () -> message(row.number)));
        buttons.addView(pill("السجل", Ui.DIM, () -> opener.openLog()));

        card.addView(caption);
        card.addView(name);
        card.addView(meta);
        card.addView(buttons);
        card.setOnClickListener(v -> opener.openNumber(row.number));
        column.addView(card);
    }

    private View pill(String label, int color, Runnable action) {
        TextView t = Ui.label(ctx, label, 13, color);
        t.setGravity(Gravity.CENTER);
        t.setBackground(Ui.glow(ctx, Ui.CARD_INNER, Ui.alpha(color, 0xAA), 14, 1f));
        t.setPadding(Ui.dp(ctx, 10), Ui.dp(ctx, 8), Ui.dp(ctx, 10), Ui.dp(ctx, 8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        int m = Ui.dp(ctx, 4);
        lp.setMargins(m, 0, m, 0);
        t.setLayoutParams(lp);
        t.setOnClickListener(v -> {
            Fx.tick();
            action.run();
        });
        return t;
    }

    private View compactRow(final CallLogStore.Row row) {
        String title = TextUtils.isEmpty(row.name) ? row.number : row.name;
        return simpleRow(title, row.time + " · " + CallLogScreen.typeLabel(row.type),
                CallLogScreen.colorFor(row.type), row.number);
    }

    private View simpleRow(String title, String subtitle, final int color, final String number) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 10), Ui.dp(ctx, 12), Ui.dp(ctx, 10));
        row.setBackground(Ui.touchable(ctx, Ui.CARD, Ui.alpha(color, 0x55), 16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, Ui.dp(ctx, 3), 0, Ui.dp(ctx, 3));
        row.setLayoutParams(lp);

        LinearLayout texts = new LinearLayout(ctx);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView titleView = Ui.label(ctx, title, 15, Ui.TEXT);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        titleView.setGravity(Gravity.RIGHT);
        titleView.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        titleView.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);

        TextView subView = Ui.label(ctx, subtitle, 11, Ui.DIM);
        subView.setSingleLine(true);
        subView.setGravity(Gravity.RIGHT);
        subView.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        subView.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        subView.setPadding(0, Ui.dp(ctx, 2), 0, 0);

        texts.addView(titleView);
        texts.addView(subView);
        row.addView(texts);
        row.setOnClickListener(v -> {
            Fx.tick();
            opener.openNumber(number);
        });
        return row;
    }

    // ---- actions ------------------------------------------------------------

    private void call(String number) {
        if (TextUtils.isEmpty(number)) {
            return;
        }
        boolean canCall = ContextCompat.checkSelfPermission(ctx, Manifest.permission.CALL_PHONE)
                == PackageManager.PERMISSION_GRANTED;
        try {
            Intent i = new Intent(canCall ? Intent.ACTION_CALL : Intent.ACTION_DIAL,
                    Uri.parse("tel:" + Uri.encode(number)));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
        } catch (Exception ignored) {
        }
    }

    private void message(String number) {
        if (TextUtils.isEmpty(number)) {
            return;
        }
        try {
            Intent i = new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(number)));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
        } catch (Exception ignored) {
        }
    }
}
