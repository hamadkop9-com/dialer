package com.hamada.dialer;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.provider.CallLog;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.AlphaAnimation;
import android.view.animation.AnimationSet;
import android.view.animation.LayoutAnimationController;
import android.view.animation.TranslateAnimation;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class CallLogScreen {

    private static final int ID_ACCENT = 1;
    private static final int ID_BADGE = 2;
    private static final int ID_NAME = 3;
    private static final int ID_DATE = 4;
    private static final int ID_TIME = 5;

    private final Context ctx;
    private final LinearLayout root;
    private final TextView countView;
    private final ListView list;
    private final LinearLayout searchBar;
    private final EditText searchInput;
    private final TextView[] pills = new TextView[4];
    private final List<Row> all = new ArrayList<>();
    private final List<Row> shown = new ArrayList<>();
    private final RowAdapter adapter;
    private int filter = -1;
    private String query = "";

    private static class Row {
        final String who;
        final String number;
        final String date;
        final String time;
        final long dur;
        final int type;

        Row(String who, String number, String date, String time, long dur, int type) {
            this.who = who;
            this.number = number;
            this.date = date;
            this.time = time;
            this.dur = dur;
            this.type = type;
        }
    }

    public CallLogScreen(Context ctx) {
        this.ctx = ctx;
        root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);

        LinearLayout bar = new LinearLayout(ctx);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        int bp = Ui.dp(ctx, 8);
        bar.setPadding(bp, Ui.dp(ctx, 12), bp, Ui.dp(ctx, 8));
        pills[0] = pill(bar, "▦", "الكل", -1);
        pills[1] = pill(bar, "↗", "صادرة", CallLog.Calls.OUTGOING_TYPE);
        pills[2] = pill(bar, "↙", "واردة", CallLog.Calls.INCOMING_TYPE);
        pills[3] = pill(bar, "✖", "فايتة", CallLog.Calls.MISSED_TYPE);
        root.addView(bar);

        LinearLayout head = new LinearLayout(ctx);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setBackground(Ui.round(ctx, Ui.CARD, Ui.NEON, 18));
        int hp = Ui.dp(ctx, 14);
        head.setPadding(hp, hp, hp, hp);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        hlp.setMargins(Ui.dp(ctx, 12), 0, Ui.dp(ctx, 12), Ui.dp(ctx, 8));
        head.setLayoutParams(hlp);

        countView = Ui.label(ctx, "—", 16, Ui.TEXT);
        countView.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        countView.setGravity(Gravity.END);
        TextView phoneIcon = Ui.label(ctx, "✆", 20, Ui.NEON);
        phoneIcon.setPadding(Ui.dp(ctx, 10), 0, 0, 0);
        head.addView(countView);
        head.addView(phoneIcon);
        root.addView(head);

        searchBar = new LinearLayout(ctx);
        searchBar.setOrientation(LinearLayout.HORIZONTAL);
        searchBar.setVisibility(View.GONE);
        searchBar.setPadding(Ui.dp(ctx, 12), 0, Ui.dp(ctx, 12), Ui.dp(ctx, 8));
        searchInput = new EditText(ctx);
        searchInput.setHint("دوّر على اسم أو رقم");
        searchInput.setHintTextColor(Ui.DIM);
        searchInput.setTextColor(Ui.TEXT);
        searchInput.setTextSize(14);
        searchInput.setSingleLine(true);
        searchInput.setBackground(Ui.round(ctx, Ui.CARD, Ui.LINE, 14));
        searchInput.setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 8), Ui.dp(ctx, 12), Ui.dp(ctx, 8));
        searchInput.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
                query = s == null ? "" : s.toString().trim();
                applyFilter();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
        searchBar.addView(searchInput);
        root.addView(searchBar);

        list = new ListView(ctx);
        list.setDivider(null);
        list.setDividerHeight(0);
        list.setBackgroundColor(Ui.BG);
        list.setPadding(0, 0, 0, Ui.dp(ctx, 6));
        list.setClipToPadding(false);
        adapter = new RowAdapter();
        list.setAdapter(adapter);
        list.setLayoutAnimation(rowAnimation());
        list.setOnItemClickListener((parent, view, position, id) -> {
            if (position < 0 || position >= shown.size()) {
                return;
            }
            Row r = shown.get(position);
            if (r.number != null && !r.number.isEmpty()) {
                Fx.tick();
                Intent i = new Intent(Intent.ACTION_DIAL,
                        Uri.parse("tel:" + Uri.encode(r.number)));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(i);
            }
        });
        root.addView(list, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout bottom = new LinearLayout(ctx);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setBackgroundColor(Ui.SURFACE);
        int bbp = Ui.dp(ctx, 6);
        bottom.setPadding(bbp, bbp, bbp, bbp);
        bottom.addView(bottomItem("⟳", "تحديث", this::load));
        bottom.addView(bottomItem("⌕", "بحث", this::toggleSearch));
        bottom.addView(bottomItem("⋮", "المزيد", this::showAbout));
        root.addView(bottom);

        paintPills();
    }

    public View getView() {
        return root;
    }

    private TextView pill(LinearLayout bar, String icon, String label, int type) {
        TextView t = new TextView(ctx);
        t.setText(icon + "  " + label);
        t.setTextSize(13);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, Ui.dp(ctx, 10), 0, Ui.dp(ctx, 10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        int m = Ui.dp(ctx, 4);
        lp.setMargins(m, 0, m, 0);
        t.setLayoutParams(lp);
        t.setOnClickListener(v -> {
            filter = type;
            Fx.tick();
            paintPills();
            applyFilter();
        });
        return t;
    }

    private void paintPills() {
        int[] types = {-1, CallLog.Calls.OUTGOING_TYPE,
                CallLog.Calls.INCOMING_TYPE, CallLog.Calls.MISSED_TYPE};
        for (int i = 0; i < pills.length; i++) {
            boolean active = types[i] == filter;
            pills[i].setBackground(active
                    ? Ui.round(ctx, Ui.NEON, 0, 18)
                    : Ui.round(ctx, Ui.CARD, 0, 18));
            pills[i].setTextColor(active ? Ui.BG : Ui.TEXT);
        }
    }

    private LinearLayout bottomItem(String icon, String label, Runnable action) {
        LinearLayout item = new LinearLayout(ctx);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER);
        item.setPadding(0, Ui.dp(ctx, 6), 0, Ui.dp(ctx, 6));
        item.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView i = Ui.label(ctx, icon, 18, Ui.NEON);
        i.setGravity(Gravity.CENTER);
        TextView l = Ui.label(ctx, label, 11, Ui.DIM);
        l.setGravity(Gravity.CENTER);

        item.addView(i);
        item.addView(l);
        item.setOnClickListener(v -> {
            Fx.tick();
            action.run();
        });
        return item;
    }

    private void toggleSearch() {
        boolean show = searchBar.getVisibility() != View.VISIBLE;
        searchBar.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) {
            searchInput.requestFocus();
        } else {
            searchInput.setText("");
            query = "";
            applyFilter();
        }
    }

    private void showAbout() {
        String version = "?";
        try {
            version = ctx.getPackageManager()
                    .getPackageInfo(ctx.getPackageName(), 0).versionName;
        } catch (Exception ignored) {
        }
        new android.app.AlertDialog.Builder(ctx)
                .setTitle("عن التطبيق")
                .setMessage("Dialer — تطبيق اتصال بديل\n\n"
                        + "الإصدار: " + version + "\n\n"
                        + "تصميم وتطوير: حماده")
                .setPositiveButton("تمام", null)
                .show();
    }

    private LayoutAnimationController rowAnimation() {
        AnimationSet set = new AnimationSet(true);
        AlphaAnimation a = new AlphaAnimation(0f, 1f);
        a.setDuration(240);
        TranslateAnimation t = new TranslateAnimation(0, 0, Ui.dp(ctx, 26), 0);
        t.setDuration(240);
        set.addAnimation(a);
        set.addAnimation(t);
        LayoutAnimationController c = new LayoutAnimationController(set, 0.05f);
        c.setOrder(LayoutAnimationController.ORDER_NORMAL);
        return c;
    }

    public void load() {
        all.clear();
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CALL_LOG)
                != PackageManager.PERMISSION_GRANTED) {
            countView.setText("محتاج الصلاحية");
            shown.clear();
            adapter.notifyDataSetChanged();
            return;
        }

        String[] projection = new String[]{
                CallLog.Calls.NUMBER,
                CallLog.Calls.CACHED_NAME,
                CallLog.Calls.TYPE,
                CallLog.Calls.DATE,
                CallLog.Calls.DURATION
        };
        SimpleDateFormat dayFmt = new SimpleDateFormat("dd/MM/yyyy", new Locale("ar"));
        SimpleDateFormat timeFmt = new SimpleDateFormat("HH:mm", new Locale("ar"));

        try (Cursor c = ctx.getContentResolver().query(CallLog.Calls.CONTENT_URI,
                projection, null, null, CallLog.Calls.DATE + " DESC")) {
            if (c != null) {
                int nNum = c.getColumnIndexOrThrow(CallLog.Calls.NUMBER);
                int nName = c.getColumnIndexOrThrow(CallLog.Calls.CACHED_NAME);
                int nType = c.getColumnIndexOrThrow(CallLog.Calls.TYPE);
                int nDate = c.getColumnIndexOrThrow(CallLog.Calls.DATE);
                int nDur = c.getColumnIndexOrThrow(CallLog.Calls.DURATION);
                while (c.moveToNext() && all.size() < 500) {
                    String name = c.getString(nName);
                    String num = c.getString(nNum);
                    String who = (name != null && !name.isEmpty())
                            ? name
                            : (num == null || num.isEmpty() ? "غير معروف" : num);
                    Date d = new Date(c.getLong(nDate));
                    all.add(new Row(who, num, dayFmt.format(d), timeFmt.format(d),
                            c.getLong(nDur), c.getInt(nType)));
                }
            }
        } catch (SecurityException e) {
            countView.setText("الصلاحية اتسحبت");
            shown.clear();
            adapter.notifyDataSetChanged();
            return;
        }

        applyFilter();
    }

    private void applyFilter() {
        shown.clear();
        for (Row r : all) {
            if (filter != -1 && r.type != filter) {
                continue;
            }
            if (!query.isEmpty()) {
                String q = query.toLowerCase(Locale.ROOT);
                String n = r.who == null ? "" : r.who.toLowerCase(Locale.ROOT);
                String num = r.number == null ? "" : r.number;
                if (!n.contains(q) && !num.contains(q)) {
                    continue;
                }
            }
            shown.add(r);
        }
        countView.setText(shown.size() + " مكالمة");
        adapter.notifyDataSetChanged();
        list.scheduleLayoutAnimation();
    }

    private String symbol(int type) {
        switch (type) {
            case CallLog.Calls.OUTGOING_TYPE:
                return "↗";
            case CallLog.Calls.INCOMING_TYPE:
                return "↙";
            case CallLog.Calls.MISSED_TYPE:
                return "✖";
            case CallLog.Calls.REJECTED_TYPE:
                return "⊘";
            case CallLog.Calls.BLOCKED_TYPE:
                return "⊘";
            default:
                return "·";
        }
    }

    private int colorFor(int type) {
        switch (type) {
            case CallLog.Calls.MISSED_TYPE:
                return Ui.RED;
            case CallLog.Calls.OUTGOING_TYPE:
                return Ui.NEON;
            default:
                return Ui.GREEN;
        }
    }

    private LinearLayout.LayoutParams lp(int w, int h, float weight, int start, int top,
                                         int end, int bottom) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h, weight);
        p.setMargins(Ui.dp(ctx, start), Ui.dp(ctx, top), Ui.dp(ctx, end), Ui.dp(ctx, bottom));
        return p;
    }

    private class RowAdapter extends BaseAdapter {

        @Override
        public int getCount() {
            return shown.size();
        }

        @Override
        public Object getItem(int position) {
            return shown.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            LinearLayout outer;
            if (convertView == null) {
                outer = new LinearLayout(ctx);
                outer.setOrientation(LinearLayout.VERTICAL);
                outer.setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 4), Ui.dp(ctx, 12), Ui.dp(ctx, 4));

                LinearLayout card = new LinearLayout(ctx);
                card.setOrientation(LinearLayout.HORIZONTAL);
                card.setGravity(Gravity.CENTER_VERTICAL);
                card.setMinimumHeight(Ui.dp(ctx, 62));
                card.setBackground(Ui.round(ctx, Ui.CARD, 0, 18));
                card.setLayoutParams(new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));

                View accent = new View(ctx);
                accent.setId(ID_ACCENT);
                accent.setLayoutParams(new LinearLayout.LayoutParams(
                        Ui.dp(ctx, 5), LinearLayout.LayoutParams.MATCH_PARENT));
                card.addView(accent);

                TextView badge = new TextView(ctx);
                badge.setId(ID_BADGE);
                badge.setGravity(Gravity.CENTER);
                badge.setTextSize(17);
                badge.setLayoutParams(lp(Ui.dp(ctx, 40), Ui.dp(ctx, 40), 0, 12, 0, 10, 0));
                card.addView(badge);

                TextView name = new TextView(ctx);
                name.setId(ID_NAME);
                name.setTextSize(16);
                name.setTextColor(Ui.TEXT);
                name.setSingleLine(true);
                name.setEllipsize(TextUtils.TruncateAt.END);
                name.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
                name.setTextDirection(View.TEXT_DIRECTION_RTL);
                name.setLayoutParams(new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
                card.addView(name);

                View line = new View(ctx);
                line.setBackgroundColor(Ui.LINE);
                line.setLayoutParams(lp(Ui.dp(ctx, 1), Ui.dp(ctx, 34), 0, 10, 0, 10, 0));
                card.addView(line);

                LinearLayout dateBox = new LinearLayout(ctx);
                dateBox.setOrientation(LinearLayout.VERTICAL);
                dateBox.setGravity(Gravity.CENTER);

                TextView date = new TextView(ctx);
                date.setId(ID_DATE);
                date.setTextSize(12);
                date.setTextColor(Ui.TEXT);
                date.setGravity(Gravity.CENTER);

                TextView time = new TextView(ctx);
                time.setId(ID_TIME);
                time.setTextSize(12);
                time.setTextColor(Ui.DIM);
                time.setGravity(Gravity.CENTER);

                dateBox.addView(date);
                dateBox.addView(time);
                card.addView(dateBox);

                TextView chev = Ui.label(ctx, "›", 22, Ui.NEON);
                chev.setLayoutParams(lp(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 0, 10, 0, 12, 0));
                card.addView(chev);

                outer.addView(card);
            } else {
                outer = (LinearLayout) convertView;
            }

            Row r = shown.get(position);
            int color = colorFor(r.type);

            View accent = outer.findViewById(ID_ACCENT);
            accent.setBackgroundColor(color);

            TextView badge = outer.findViewById(ID_BADGE);
            badge.setText(symbol(r.type));
            badge.setTextColor(color);
            badge.setBackground(Ui.round(ctx, blend(color), 0, 20));

            ((TextView) outer.findViewById(ID_NAME)).setText(r.who);
            ((TextView) outer.findViewById(ID_DATE)).setText(r.date);
            ((TextView) outer.findViewById(ID_TIME)).setText(r.time);
            return outer;
        }
    }

    private int blend(int color) {
        int r = (int) (Color.red(color) * 0.16f);
        int g = (int) (Color.green(color) * 0.16f);
        int b = (int) (Color.blue(color) * 0.16f);
        return Color.rgb(r, g, b);
    }
}
