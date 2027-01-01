package com.hamada.dialer;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.CallLog;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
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

    private static final int ID_SYM = 1;
    private static final int ID_NAME = 2;
    private static final int ID_META = 3;

    private final Context ctx;
    private final LinearLayout root;
    private final TextView status;
    private final List<Row> rows = new ArrayList<>();
    private final RowAdapter adapter;
    private int filter = -1;

    private static class Row {
        final String who;
        final String number;
        final String when;
        final long dur;
        final int type;

        Row(String who, String number, String when, long dur, int type) {
            this.who = who;
            this.number = number;
            this.when = when;
            this.dur = dur;
            this.type = type;
        }
    }

    public CallLogScreen(Context ctx) {
        this.ctx = ctx;
        root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);

        int p = Ui.dp(ctx, 12);
        LinearLayout bar = new LinearLayout(ctx);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(p, p, p, p);

        bar.addView(filterButton("الكل", -1));
        bar.addView(filterButton("صادرة", CallLog.Calls.OUTGOING_TYPE));
        bar.addView(filterButton("واردة", CallLog.Calls.INCOMING_TYPE));
        bar.addView(filterButton("فايتة", CallLog.Calls.MISSED_TYPE));
        root.addView(bar);

        status = Ui.label(ctx, "", 13, Ui.DIM);
        status.setPadding(p, 0, p, Ui.dp(ctx, 8));
        root.addView(status);

        ListView list = new ListView(ctx);
        list.setDivider(null);
        list.setDividerHeight(0);
        list.setBackgroundColor(Ui.BG);
        adapter = new RowAdapter();
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, position, id) -> {
            Row r = rows.get(position);
            if (r.number != null && !r.number.isEmpty()) {
                Intent i = new Intent(Intent.ACTION_DIAL,
                        Uri.parse("tel:" + Uri.encode(r.number)));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(i);
            }
        });
        root.addView(list, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
    }

    public View getView() {
        return root;
    }

    private Button filterButton(String label, int type) {
        Button b = Ui.button(ctx, label, 13, Ui.TEXT, Ui.SURFACE, Ui.NEON);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        int m = Ui.dp(ctx, 4);
        lp.setMargins(m, 0, m, 0);
        b.setLayoutParams(lp);
        b.setOnClickListener(v -> {
            filter = type;
            load();
        });
        return b;
    }

    public void load() {
        rows.clear();
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CALL_LOG)
                != PackageManager.PERMISSION_GRANTED) {
            status.setText("محتاج صلاحية قراءة سجل المكالمات");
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
        String selection = filter == -1 ? null : CallLog.Calls.TYPE + " = ?";
        String[] args = filter == -1 ? null : new String[]{String.valueOf(filter)};
        SimpleDateFormat fmt = new SimpleDateFormat("dd/MM HH:mm", new Locale("ar"));

        try (Cursor c = ctx.getContentResolver().query(CallLog.Calls.CONTENT_URI,
                projection, selection, args, CallLog.Calls.DATE + " DESC")) {
            if (c != null) {
                int nNum = c.getColumnIndexOrThrow(CallLog.Calls.NUMBER);
                int nName = c.getColumnIndexOrThrow(CallLog.Calls.CACHED_NAME);
                int nType = c.getColumnIndexOrThrow(CallLog.Calls.TYPE);
                int nDate = c.getColumnIndexOrThrow(CallLog.Calls.DATE);
                int nDur = c.getColumnIndexOrThrow(CallLog.Calls.DURATION);
                while (c.moveToNext() && rows.size() < 300) {
                    String name = c.getString(nName);
                    String num = c.getString(nNum);
                    String who = (name != null && !name.isEmpty())
                            ? name
                            : (num == null || num.isEmpty() ? "غير معروف" : num);
                    rows.add(new Row(who, num, fmt.format(new Date(c.getLong(nDate))),
                            c.getLong(nDur), c.getInt(nType)));
                }
            }
        } catch (SecurityException e) {
            status.setText("الصلاحية اتسحبت");
            adapter.notifyDataSetChanged();
            return;
        }

        status.setText(rows.size() + " مكالمة");
        adapter.notifyDataSetChanged();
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
                return Ui.GREEN;
            default:
                return Ui.NEON;
        }
    }

    private class RowAdapter extends BaseAdapter {

        @Override
        public int getCount() {
            return rows.size();
        }

        @Override
        public Object getItem(int position) {
            return rows.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            LinearLayout row;
            if (convertView == null) {
                row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
                row.setPadding(Ui.dp(ctx, 16), Ui.dp(ctx, 10),
                        Ui.dp(ctx, 16), Ui.dp(ctx, 10));

                TextView sym = new TextView(ctx);
                sym.setId(ID_SYM);
                sym.setWidth(Ui.dp(ctx, 28));
                sym.setGravity(Gravity.CENTER);
                sym.setTextSize(17);

                LinearLayout col = new LinearLayout(ctx);
                col.setOrientation(LinearLayout.VERTICAL);
                col.setLayoutParams(new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                col.setPadding(Ui.dp(ctx, 10), 0, 0, 0);

                TextView name = new TextView(ctx);
                name.setId(ID_NAME);
                name.setTextSize(16);
                name.setTextColor(Ui.TEXT);
                name.setSingleLine(true);
                name.setEllipsize(TextUtils.TruncateAt.END);
                name.setTextDirection(View.TEXT_DIRECTION_RTL);

                TextView meta = new TextView(ctx);
                meta.setId(ID_META);
                meta.setTextSize(12);
                meta.setTextColor(Ui.DIM);

                col.addView(name);
                col.addView(meta);

                row.addView(sym);
                row.addView(col);
            } else {
                row = (LinearLayout) convertView;
            }

            Row r = rows.get(position);
            TextView sym = row.findViewById(ID_SYM);
            sym.setText(symbol(r.type));
            sym.setTextColor(colorFor(r.type));
            ((TextView) row.findViewById(ID_NAME)).setText(r.who);
            ((TextView) row.findViewById(ID_META)).setText(r.when + "  ·  " + r.dur + " ث");
            return row;
        }
    }
}
