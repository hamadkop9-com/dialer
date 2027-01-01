package com.hamada.dialer;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.ContactsContract;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.ContextCompat;

import java.util.ArrayList;
import java.util.List;

public class ContactsScreen {

    private static final int ID_NAME = 1;
    private static final int ID_NUM = 2;

    private final Context ctx;
    private final LinearLayout root;
    private final TextView status;
    private final List<String[]> rows = new ArrayList<>();
    private final ContactAdapter adapter;

    public ContactsScreen(Context ctx) {
        this.ctx = ctx;
        root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);

        status = Ui.label(ctx, "", 13, Ui.DIM);
        status.setPadding(Ui.dp(ctx, 16), Ui.dp(ctx, 12), Ui.dp(ctx, 16), Ui.dp(ctx, 8));
        root.addView(status);

        ListView list = new ListView(ctx);
        list.setDivider(null);
        list.setDividerHeight(0);
        list.setBackgroundColor(Ui.BG);
        adapter = new ContactAdapter();
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, position, id) -> {
            String number = rows.get(position)[1];
            if (number != null && !number.isEmpty()) {
                Intent i = new Intent(Intent.ACTION_DIAL,
                        Uri.parse("tel:" + Uri.encode(number)));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(i);
            }
        });
        // Long press: star or unstar, the same list the favourites tab shows.
        list.setOnItemLongClickListener((parent, view, position, id) -> {
            if (position < 0 || position >= rows.size()) {
                return false;
            }
            String number = rows.get(position)[1];
            if (number == null || number.isEmpty()) {
                return false;
            }
            boolean added = Store.toggleFavourite(ctx, number);
            Toast.makeText(ctx, added ? "اتضافت للمفضلة" : "اتشالت من المفضلة",
                    Toast.LENGTH_SHORT).show();
            return true;
        });
        root.addView(list, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
    }

    public View getView() {
        return root;
    }

    public void load() {
        rows.clear();
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CONTACTS)
                != PackageManager.PERMISSION_GRANTED) {
            status.setText("محتاج صلاحية جهات الاتصال");
            adapter.notifyDataSetChanged();
            return;
        }

        String[] projection = new String[]{
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
        };

        try (Cursor c = ctx.getContentResolver().query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection, null, null,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC")) {
            if (c != null) {
                int nName = c.getColumnIndexOrThrow(
                        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME);
                int nNum = c.getColumnIndexOrThrow(
                        ContactsContract.CommonDataKinds.Phone.NUMBER);
                while (c.moveToNext() && rows.size() < 500) {
                    String name = c.getString(nName);
                    String num = c.getString(nNum);
                    rows.add(new String[]{name == null ? "" : name, num == null ? "" : num});
                }
            }
        } catch (SecurityException e) {
            status.setText("الصلاحية اتسحبت");
            adapter.notifyDataSetChanged();
            return;
        }

        status.setText(rows.size() + " جهة اتصال");
        adapter.notifyDataSetChanged();
    }

    private class ContactAdapter extends BaseAdapter {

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
                row.setOrientation(LinearLayout.VERTICAL);
                row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
                row.setPadding(Ui.dp(ctx, 16), Ui.dp(ctx, 10),
                        Ui.dp(ctx, 16), Ui.dp(ctx, 10));

                TextView name = new TextView(ctx);
                name.setId(ID_NAME);
                name.setTextSize(16);
                name.setTextColor(Ui.TEXT);
                name.setTextDirection(View.TEXT_DIRECTION_RTL);

                TextView num = new TextView(ctx);
                num.setId(ID_NUM);
                num.setTextSize(12);
                num.setTextColor(Ui.NEON);

                row.addView(name);
                row.addView(num);
            } else {
                row = (LinearLayout) convertView;
            }

            String[] r = rows.get(position);
            ((TextView) row.findViewById(ID_NAME)).setText(r[0].isEmpty() ? r[1] : r[0]);
            ((TextView) row.findViewById(ID_NUM)).setText(r[1]);
            return row;
        }
    }
}
