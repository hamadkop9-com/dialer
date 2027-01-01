package com.hamada.dialer;

import android.Manifest;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.os.Bundle;
import android.provider.CallLog;
import android.widget.ArrayAdapter;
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

    private ListView list;
    private TextView status;
    private final List<String> rows = new ArrayList<>();
    private ArrayAdapter<String> adapter;
    private int filter = -1;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(8, 8, 8, 8);

        addFilterButton(bar, "الكل", -1);
        addFilterButton(bar, "صادرة", CallLog.Calls.OUTGOING_TYPE);
        addFilterButton(bar, "واردة", CallLog.Calls.INCOMING_TYPE);
        addFilterButton(bar, "فايتة", CallLog.Calls.MISSED_TYPE);

        root.addView(bar);

        status = new TextView(this);
        status.setPadding(24, 8, 24, 8);
        root.addView(status);

        list = new ListView(this);
        adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, rows);
        list.setAdapter(adapter);
        root.addView(list, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        ensurePermission();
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
        rows.clear();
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
                while (c.moveToNext() && rows.size() < 300) {
                    String name = c.getString(nName);
                    String num = c.getString(nNum);
                    int type = c.getInt(nType);
                    long date = c.getLong(nDate);
                    long dur = c.getLong(nDur);
                    String who = (name != null && !name.isEmpty())
                            ? name : (num == null ? "?" : num);
                    rows.add(symbol(type) + "  " + who + "\n"
                            + fmt.format(new Date(date)) + "  ·  " + dur + " ث");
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
}
