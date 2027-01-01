package com.hamada.dialer;

import android.Manifest;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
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
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.ContextCompat;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Call log screen.
 *
 * Visual language (see the reference mock-up): rounded navy cards with a thin
 * glowing rim in the call-type colour, a thick colour stripe on the start edge,
 * a glowing icon ring, a glowing summary card on top, a floating command bar
 * over the list, and a date/time stack next to the chevron.
 */
public class CallLogScreen {

    private static final int ID_ACCENT = 1;
    private static final int ID_ICON = 2;
    private static final int ID_NAME = 3;
    private static final int ID_NUMBER = 4;
    private static final int ID_DATE = 5;
    private static final int ID_TIME = 6;
    private static final int ID_TYPE = 7;

    private final Context ctx;
    private final LinearLayout root;
    private final TextView countView;
    private final ListView list;
    private final LinearLayout searchBar;
    private final EditText searchInput;
    private final TextView[] pills = new TextView[4];
    private final List<Row> all = new ArrayList<>();
    private final List<Row> shown = new ArrayList<>();
    private final Map<Integer, Drawable> cardBacks = new HashMap<>();
    private final Map<Integer, Drawable> rings = new HashMap<>();
    private final RowAdapter adapter;
    private final Runnable onRequestDefault;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private int filter = -1;
    private String query = "";

    private static class Row {
        final String name;
        final String number;
        final String date;
        final String time;
        final long dur;
        final int type;

        Row(String name, String number, String date, String time, long dur, int type) {
            this.name = name;
            this.number = number;
            this.date = date;
            this.time = time;
            this.dur = dur;
            this.type = type;
        }
    }

    public CallLogScreen(Context ctx, Runnable onRequestDefault) {
        this.ctx = ctx;
        this.onRequestDefault = onRequestDefault;
        root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);

        // ---- summary card: count on the right, glowing phone on the left ----
        LinearLayout head = new LinearLayout(ctx);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setBackground(Ui.glow(ctx, Ui.CARD, Ui.NEON, 24, 1.3f));
        int hp = Ui.dp(ctx, 18);
        head.setPadding(hp, hp, hp, hp);
        head.setMinimumHeight(Ui.dp(ctx, 68));
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        hlp.setMargins(Ui.dp(ctx, 12), Ui.dp(ctx, 10), Ui.dp(ctx, 12), Ui.dp(ctx, 10));
        head.setLayoutParams(hlp);

        countView = Ui.label(ctx, "—", 18, Ui.TEXT);
        countView.setTypeface(Typeface.DEFAULT_BOLD);
        countView.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        // Absolute RIGHT, not START: a line that starts with digits is an LTR
        // paragraph, and a paragraph-relative START alignment pushed it to the
        // left edge even inside an RTL layout.
        countView.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        countView.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);

        ImageView phoneIcon = new ImageView(ctx);
        phoneIcon.setImageDrawable(Glyphs.glow(Glyphs.CALL, Ui.NEON));
        phoneIcon.setLayoutParams(new LinearLayout.LayoutParams(
                Ui.dp(ctx, 28), Ui.dp(ctx, 28)));

        head.addView(countView);
        head.addView(phoneIcon);
        root.addView(head);

        // ---- filters (kept from the previous build) ----
        LinearLayout bar = new LinearLayout(ctx);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(Ui.dp(ctx, 12), 0, Ui.dp(ctx, 12), Ui.dp(ctx, 4));
        pills[0] = pill(bar, "الكل", -1);
        pills[1] = pill(bar, "صادرة", CallLog.Calls.OUTGOING_TYPE);
        pills[2] = pill(bar, "واردة", CallLog.Calls.INCOMING_TYPE);
        pills[3] = pill(bar, "فايتة", CallLog.Calls.MISSED_TYPE);
        root.addView(bar);

        // ---- search field ----
        searchBar = new LinearLayout(ctx);
        searchBar.setOrientation(LinearLayout.HORIZONTAL);
        searchBar.setVisibility(View.GONE);
        searchBar.setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 4), Ui.dp(ctx, 12), Ui.dp(ctx, 6));
        searchInput = new EditText(ctx);
        searchInput.setHint("دوّر على اسم أو رقم");
        searchInput.setHintTextColor(Ui.DIM);
        searchInput.setTextColor(Ui.TEXT);
        searchInput.setTextSize(14);
        searchInput.setSingleLine(true);
        searchInput.setBackground(Ui.glow(ctx, Ui.CARD_INNER, Ui.NEON, 16, 1f));
        searchInput.setPadding(Ui.dp(ctx, 14), Ui.dp(ctx, 10), Ui.dp(ctx, 14), Ui.dp(ctx, 10));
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

        // ---- list + floating command bar ----
        FrameLayout stack = new FrameLayout(ctx);

        list = new ListView(ctx);
        list.setDivider(null);
        list.setDividerHeight(0);
        list.setBackgroundColor(Ui.BG);
        list.setClipToPadding(false);
        list.setSelector(new ColorDrawable(0x00000000));
        list.setPadding(0, Ui.dp(ctx, 4), 0, Ui.dp(ctx, 100));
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
        // Long press a row: call, star it, or block the number.
        list.setOnItemLongClickListener((parent, view, position, id) -> {
            if (position < 0 || position >= shown.size()) {
                return false;
            }
            Fx.tick();
            showRowMenu(shown.get(position));
            return true;
        });
        stack.addView(list, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        LinearLayout floatBar = new LinearLayout(ctx);
        floatBar.setOrientation(LinearLayout.HORIZONTAL);
        floatBar.setGravity(Gravity.CENTER_VERTICAL);
        floatBar.setPadding(Ui.dp(ctx, 6), Ui.dp(ctx, 6), Ui.dp(ctx, 6), Ui.dp(ctx, 6));
        floatBar.setBackground(Ui.glow(ctx, Ui.alpha(Ui.SURFACE, 0xF2), Ui.alpha(Ui.NEON, 0x66), 26, 1f));
        // No refresh button: the log reloads itself in onResume (returning to the
        // app, or coming back from a call). Search and more now split the width.
        floatBar.addView(floatButton(Glyphs.SEARCH, "بحث", this::toggleSearch));
        floatBar.addView(floatButton(Glyphs.MORE, "المزيد", this::showMore));

        FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT);
        flp.gravity = Gravity.BOTTOM;
        flp.setMargins(Ui.dp(ctx, 12), 0, Ui.dp(ctx, 12), Ui.dp(ctx, 14));
        floatBar.setLayoutParams(flp);
        stack.addView(floatBar);

        // Keep the last row fully visible above the floating bar.
        floatBar.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int wanted = v.getHeight() + Ui.dp(ctx, 34);
            if (list.getPaddingBottom() != wanted) {
                list.setPadding(list.getPaddingLeft(), list.getPaddingTop(),
                        list.getPaddingRight(), wanted);
            }
        });

        root.addView(stack, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        paintPills();
    }

    public View getView() {
        return root;
    }

    private TextView pill(LinearLayout bar, String label, int type) {
        TextView t = new TextView(ctx);
        t.setText(label);
        t.setTextSize(12);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, Ui.dp(ctx, 8), 0, Ui.dp(ctx, 8));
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
                    ? Ui.glow(ctx, Ui.alpha(Ui.NEON, 0x1A), Ui.NEON, 14, 1f)
                    : Ui.round(ctx, 0x00000000, Ui.alpha(Ui.DIM, 0x55), 14));
            pills[i].setTextColor(active ? Ui.NEON : Ui.DIM);
            pills[i].setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        }
    }

    private View floatButton(String glyph, String label, Runnable action) {
        LinearLayout b = new LinearLayout(ctx);
        b.setOrientation(LinearLayout.HORIZONTAL);
        b.setGravity(Gravity.CENTER);
        b.setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 9), Ui.dp(ctx, 12), Ui.dp(ctx, 9));
        b.setBackground(Ui.glow(ctx, Ui.CARD_INNER, Ui.alpha(Ui.NEON, 0xCC), 18, 1f));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        int m = Ui.dp(ctx, 4);
        lp.setMargins(m, 0, m, 0);
        b.setLayoutParams(lp);

        ImageView icon = new ImageView(ctx);
        icon.setImageDrawable(Glyphs.make(glyph, Ui.NEON));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                Ui.dp(ctx, 16), Ui.dp(ctx, 16));
        ilp.setMarginEnd(Ui.dp(ctx, 6));
        icon.setLayoutParams(ilp);

        TextView text = Ui.label(ctx, label, 12, Ui.TEXT);
        text.setSingleLine(true);

        b.addView(icon);
        b.addView(text);
        b.setOnClickListener(v -> {
            Fx.tick();
            action.run();
        });
        return b;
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

    /** The «المزيد» menu: export, blocked numbers, default dialer, about. */
    private void showMore() {
        CharSequence[] items = {
                "تصدير سجل المكالمات (CSV)",
                "الأرقام المحظورة",
                "تعيين كتطبيق افتراضي",
                "عن التطبيق"
        };
        new AlertDialog.Builder(ctx)
                .setTitle("المزيد")
                .setItems(items, (dialog, which) -> {
                    if (which == 0) {
                        exportLog();
                    } else if (which == 1) {
                        showBlocked();
                    } else if (which == 2) {
                        if (onRequestDefault != null) {
                            onRequestDefault.run();
                        }
                    } else {
                        showAbout();
                    }
                })
                .show();
    }

    /** Long press on a call: call back, add/remove the star, block or unblock. */
    private void showRowMenu(final Row row) {
        final String number = row.number;
        if (number == null || number.isEmpty()) {
            return;
        }
        final boolean favourite = Store.isFavourite(ctx, number);
        final boolean blocked = Store.isBlocked(ctx, number);
        CharSequence[] items = {
                "اتصال",
                favourite ? "إزالة من المفضلة" : "إضافة للمفضلة",
                blocked ? "إلغاء الحظر" : "حظر الرقم"
        };
        new AlertDialog.Builder(ctx)
                .setTitle(row.name == null || row.name.isEmpty() ? number : row.name)
                .setItems(items, (dialog, which) -> {
                    if (which == 0) {
                        dial(number);
                    } else if (which == 1) {
                        boolean added = Store.toggleFavourite(ctx, number);
                        toast(added ? "اتضافت للمفضلة" : "اتشالت من المفضلة");
                    } else {
                        boolean now = Store.toggleBlocked(ctx, number);
                        toast(now ? "الرقم اتحظر — المكالمات الجاية منه هتترفض"
                                : "اتشال الحظر عن الرقم");
                    }
                })
                .show();
    }

    private void showBlocked() {
        final List<String[]> blocked = Store.blocked(ctx);
        if (blocked.isEmpty()) {
            new AlertDialog.Builder(ctx)
                    .setTitle("الأرقام المحظورة")
                    .setMessage("مفيش أرقام محظورة.\nاضغط مطولاً على أي مكالمة في السجل واختار «حظر الرقم».")
                    .setPositiveButton("تمام", null)
                    .show();
            return;
        }
        CharSequence[] items = new CharSequence[blocked.size()];
        for (int i = 0; i < blocked.size(); i++) {
            items[i] = blocked.get(i)[1] + "  —  إلغاء الحظر";
        }
        new AlertDialog.Builder(ctx)
                .setTitle("الأرقام المحظورة")
                .setItems(items, (dialog, which) -> {
                    Store.unblock(ctx, blocked.get(which)[1]);
                    toast("اتشال الحظر عن " + blocked.get(which)[1]);
                    showBlocked();
                })
                .setNegativeButton("إغلاق", null)
                .show();
    }

    private void exportLog() {
        toast("بيتصدّر سجل المكالمات...");
        new Thread(() -> {
            final String message = CallLogExport.write(ctx);
            handler.post(() -> Toast.makeText(ctx, message, Toast.LENGTH_LONG).show());
        }, "call-log-export").start();
    }

    private void dial(String number) {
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

    private void toast(String text) {
        Toast.makeText(ctx, text, Toast.LENGTH_SHORT).show();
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

    /** Called from the missed-call notification: land on the missed filter. */
    public void showMissed() {
        filter = CallLog.Calls.MISSED_TYPE;
        paintPills();
        load();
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
                    Date d = new Date(c.getLong(nDate));
                    all.add(new Row(
                            name == null ? "" : name.trim(),
                            num == null ? "" : num.trim(),
                            dayFmt.format(d), timeFmt.format(d),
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
                String n = r.name == null ? "" : r.name.toLowerCase(Locale.ROOT);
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

    private int colorFor(int type) {
        switch (type) {
            case CallLog.Calls.MISSED_TYPE:
            case CallLog.Calls.REJECTED_TYPE:
            case CallLog.Calls.BLOCKED_TYPE:
                return Ui.RED;
            case CallLog.Calls.OUTGOING_TYPE:
                return Ui.NEON;
            default:
                return Ui.GREEN;
        }
    }

    /** Caption under the name: the kind of call, in the row's own colour. */
    private String typeLabel(int type) {
        switch (type) {
            case CallLog.Calls.OUTGOING_TYPE:
                return "صادرة";
            case CallLog.Calls.INCOMING_TYPE:
                return "واردة";
            case CallLog.Calls.MISSED_TYPE:
            case CallLog.Calls.REJECTED_TYPE:
            case CallLog.Calls.BLOCKED_TYPE:
                return "فائتة";
            case CallLog.Calls.VOICEMAIL_TYPE:
                return "بريد صوتي";
            default:
                return "واردة";
        }
    }

    private String glyphFor(int type) {
        switch (type) {
            case CallLog.Calls.MISSED_TYPE:
            case CallLog.Calls.REJECTED_TYPE:
            case CallLog.Calls.BLOCKED_TYPE:
                return Glyphs.MISSED;
            case CallLog.Calls.OUTGOING_TYPE:
                return Glyphs.OUT;
            default:
                return Glyphs.CALL;
        }
    }

    private Drawable cardFor(int type) {
        Drawable d = cardBacks.get(type);
        if (d == null) {
            d = Ui.glow(ctx, Ui.CARD, colorFor(type), 20, 1.2f);
            cardBacks.put(type, d);
        }
        return d;
    }

    private Drawable ringFor(int type) {
        Drawable d = rings.get(type);
        if (d == null) {
            d = Ui.ring(ctx, colorFor(type), 1.4f);
            rings.put(type, d);
        }
        return d;
    }

    private LinearLayout.LayoutParams lp(int w, int h, float weight, int start, int top,
                                         int end, int bottom) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h, weight);
        p.setMarginStart(Ui.dp(ctx, start));
        p.setMarginEnd(Ui.dp(ctx, end));
        p.topMargin = Ui.dp(ctx, top);
        p.bottomMargin = Ui.dp(ctx, bottom);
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
            LinearLayout card;
            if (convertView == null) {
                card = new LinearLayout(ctx);
                card.setOrientation(LinearLayout.HORIZONTAL);
                card.setGravity(Gravity.CENTER_VERTICAL);
                card.setMinimumHeight(Ui.dp(ctx, 80));
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                clp.setMargins(Ui.dp(ctx, 12), Ui.dp(ctx, 5), Ui.dp(ctx, 12), Ui.dp(ctx, 5));
                card.setLayoutParams(clp);

                View accent = new View(ctx);
                accent.setId(ID_ACCENT);
                accent.setLayoutParams(lp(Ui.dp(ctx, 6), Ui.dp(ctx, 54), 0, 0, 0, 12, 0));
                card.addView(accent);

                FrameLayout iconBox = new FrameLayout(ctx);
                iconBox.setLayoutParams(new LinearLayout.LayoutParams(
                        Ui.dp(ctx, 44), Ui.dp(ctx, 44)));
                ImageView icon = new ImageView(ctx);
                icon.setId(ID_ICON);
                icon.setLayoutParams(new FrameLayout.LayoutParams(
                        Ui.dp(ctx, 20), Ui.dp(ctx, 20), Gravity.CENTER));
                iconBox.addView(icon);
                card.addView(iconBox);

                LinearLayout texts = new LinearLayout(ctx);
                texts.setOrientation(LinearLayout.VERTICAL);
                texts.setGravity(Gravity.CENTER_VERTICAL);
                texts.setLayoutParams(lp(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f, 12, 0, 8, 0));

                TextView name = new TextView(ctx);
                name.setId(ID_NAME);
                name.setTextSize(16);
                name.setTextColor(Ui.TEXT);
                name.setSingleLine(true);
                name.setEllipsize(TextUtils.TruncateAt.END);
                // Absolute right alignment plus view-start text alignment. A Latin
                // name ("Umm Youssef") is an LTR paragraph, and the old START
                // gravity resolved to a paragraph-relative alignment, which pushed
                // it to the left edge. Now every name ends on the same right column.
                name.setGravity(Gravity.RIGHT);
                name.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
                name.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
                name.setLayoutParams(new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));

                TextView number = new TextView(ctx);
                number.setId(ID_NUMBER);
                number.setTextSize(13);
                number.setTextColor(Ui.DIM);
                number.setSingleLine(true);
                number.setEllipsize(TextUtils.TruncateAt.END);
                number.setGravity(Gravity.RIGHT);
                number.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
                number.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
                number.setLayoutParams(new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));

                // Small caption under the name/number with the kind of call, in the
                // same colour as the row (cyan outgoing, green incoming, red missed).
                TextView type = new TextView(ctx);
                type.setId(ID_TYPE);
                type.setTextSize(11);
                type.setTextColor(Ui.DIM);
                type.setSingleLine(true);
                type.setGravity(Gravity.RIGHT);
                type.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
                type.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
                type.setPadding(0, Ui.dp(ctx, 2), 0, 0);
                type.setLayoutParams(new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));

                texts.addView(name);
                texts.addView(number);
                texts.addView(type);
                card.addView(texts);

                LinearLayout stamp = new LinearLayout(ctx);
                stamp.setOrientation(LinearLayout.VERTICAL);
                stamp.setGravity(Gravity.CENTER);
                stamp.setLayoutParams(lp(LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 0, 0, 0, 10, 0));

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

                stamp.addView(date);
                stamp.addView(time);
                card.addView(stamp);

                ImageView chev = new ImageView(ctx);
                chev.setImageDrawable(Glyphs.make(Glyphs.CHEVRON, Ui.NEON));
                chev.setLayoutParams(lp(Ui.dp(ctx, 20), Ui.dp(ctx, 20), 0, 0, 0, 8, 0));
                card.addView(chev);
            } else {
                card = (LinearLayout) convertView;
            }

            Row r = shown.get(position);
            int color = colorFor(r.type);

            card.setBackground(cardFor(r.type));
            card.findViewById(ID_ACCENT).setBackground(Ui.bar(ctx, color, 6, 3));

            FrameLayout iconBox = (FrameLayout) card.findViewById(ID_ICON).getParent();
            iconBox.setBackground(ringFor(r.type));
            ((ImageView) card.findViewById(ID_ICON))
                    .setImageDrawable(Glyphs.make(glyphFor(r.type), color));

            TextView name = card.findViewById(ID_NAME);
            TextView number = card.findViewById(ID_NUMBER);
            boolean hasName = r.name != null && !r.name.isEmpty();
            if (hasName) {
                name.setText(r.name);
                number.setText(r.number);
                number.setVisibility(View.VISIBLE);
            } else {
                // No contact name: the number itself is the title, and it stays
                // in the same right-aligned column as the names.
                name.setText(r.number.isEmpty() ? "غير معروف" : r.number);
                number.setVisibility(View.GONE);
            }
            name.setTextColor(Ui.TEXT);

            TextView type = card.findViewById(ID_TYPE);
            type.setText(typeLabel(r.type));
            type.setTextColor(color);

            ((TextView) card.findViewById(ID_DATE)).setText(r.date);
            ((TextView) card.findViewById(ID_TIME)).setText(r.time);
            return card;
        }
    }
}
