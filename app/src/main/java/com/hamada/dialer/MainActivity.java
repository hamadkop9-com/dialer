package com.hamada.dialer;

import android.Manifest;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.os.Bundle;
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

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MainActivity extends AppCompatActivity {

    private static final int REQ_CALL_LOG = 100;
    private static final int ID_SYM = 1;
    private static final int ID_NAME = 2;
    private static final int ID_META = 3;

    private TextView status;
    private final List<Call> calls = new ArrayList<>();
    private CallAdapter adapter;
    private int filter = -1;

    private static class Call {
        final String who;
        final String when;
        final long dur;
        final int type;

        Call(String who, String when, long dur, int type) {
            this.who = who;
            this.when = when;
            this.dur = dur;
            this.type = type;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(dp(8), dp(8), dp(8), dp(8));

        addFilterButton(bar, "الكل", -1);
        addFilterButton(bar, "صادرة", CallLog.Calls.OUTGOING_TYPE);
        addFilterButton(bar, "واردة", CallLog.Calls.INCOMING_TYPE);
        addFilterButton(bar, "فايتة", CallLog.Calls.MISSED_TYPE);

        root.addView(bar);

        status = new TextView(this);
        status.setPadding(dp(16), dp(8), dp(16), dp(8));
        root.addView(status);

        ListView list = new ListView(this);
        adapter = new CallAdapter();
        list.setAdapter(adapter);
        list.setDivider(null);
        root.addView(list, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        ensurePermission();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private void addFilterButton(LinearLayout bar, String label, int type) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        b.setOnClickListener(v -> {
            filter = type;
            loadCalls();
        });
        bar.addView(b);
    }

    private void ensurePermission() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CALL_LOG)
                == PackageManager.PERMISSION_GRANTED) {
            loadCalls();
        } else {
            status.setText("محتاج صلاحية قراءة سجل المكالمات");
            ActivityCompat.requestPermissions(this,
                    new String[]{Manifest.permission.READ_CALL_LOG,
                            Manifest.permission.READ_CONTACTS},
                    REQ_CALL_LOG);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_CALL_LOG) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                loadCalls();
            } else {
                status.setText("من غير الصلاحية مش هقدر أقرا السجل");
            }
        }
    }

    private void loadCalls() {
        calls.clear();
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

        try (Cursor c = getContentResolver().query(CallLog.Calls.CONTENT_URI,
                projection, selection, args, CallLog.Calls.DATE + " DESC")) {
            if (c != null) {
                int nNum = c.getColumnIndexOrThrow(CallLog.Calls.NUMBER);
                int nName = c.getColumnIndexOrThrow(CallLog.Calls.CACHED_NAME);
                int nType = c.getColumnIndexOrThrow(CallLog.Calls.TYPE);
                int nDate = c.getColumnIndexOrThrow(CallLog.Calls.DATE);
                int nDur = c.getColumnIndexOrThrow(CallLog.Calls.DURATION);
                while (c.moveToNext() && calls.size() < 300) {
                    String name = c.getString(nName);
                    String num = c.getString(nNum);
                    String who = (name != null && !name.isEmpty())
                            ? name : (num == null ? "?" : num);
                    calls.add(new Call(who,
                            fmt.format(new Date(c.getLong(nDate))),
                            c.getLong(nDur),
                            c.getInt(nType)));
                }
            }
        } catch (SecurityException e) {
            status.setText("الصلاحية اتسحبت");
            adapter.notifyDataSetChanged();
            return;
        }
        status.setText(calls.size() + " مكالمة");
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

    private class CallAdapter extends BaseAdapter {

        @Override
        public int getCount() {
            return calls.size();
        }

        @Override
        public Object getItem(int position) {
            return calls.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            LinearLayout row;
            if (convertView == null) {
                row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
                row.setPadding(dp(16), dp(12), dp(16), dp(12));

                TextView sym = new TextView(MainActivity.this);
                sym.setId(ID_SYM);
                sym.setWidth(dp(28));
                sym.setGravity(Gravity.CENTER);
                sym.setTextSize(16);
                row.addView(sym);

                LinearLayout col = new LinearLayout(MainActivity.this);
                col.setOrientation(LinearLayout.VERTICAL);
                col.setLayoutParams(new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                col.setPadding(dp(12), 0, 0, 0);

                TextView name = new TextView(MainActivity.this);
                name.setId(ID_NAME);
                name.setTextSize(16);
                name.setSingleLine(true);
                name.setEllipsize(TextUtils.TruncateAt.END);

                TextView meta = new TextView(MainActivity.this);
                meta.setId(ID_META);
                meta.setTextSize(12);
                meta.setAlpha(0.6f);

                col.addView(name);
                col.addView(meta);
                row.addView(col);
            } else {
                row = (LinearLayout) convertView;
            }

            Call c = calls.get(position);
            ((TextView) row.findViewById(ID_SYM)).setText(symbol(c.type));
            ((TextView) row.findViewById(ID_NAME)).setText(c.who);
            ((TextView) row.findViewById(ID_META)).setText(c.when + "  ·  " + c.dur + " ث");
            return row;
        }
    }
}
