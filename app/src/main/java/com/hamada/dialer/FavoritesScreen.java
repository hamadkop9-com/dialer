package com.hamada.dialer;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.ContactsContract;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.ContextCompat;

import java.util.ArrayList;
import java.util.List;

/**
 * The favourites tab: only the numbers the user starred, in the same neon
 * cards as the call log. Tap calls, long press takes the star away.
 */
public class FavoritesScreen {

    private static final int ID_NAME = 1;
    private static final int ID_NUMBER = 2;

    private final Context ctx;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final LinearLayout root;
    private final TextView status;
    private final ListView list;
    private final List<String[]> rows = new ArrayList<>();
    private final FavAdapter adapter;
    private boolean loading = false;

    public FavoritesScreen(Context ctx) {
        this.ctx = ctx;

        root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);

        status = Ui.label(ctx, "", 13, Ui.DIM);
        status.setGravity(Gravity.RIGHT);
        status.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        status.setPadding(Ui.dp(ctx, 16), Ui.dp(ctx, 14), Ui.dp(ctx, 16), Ui.dp(ctx, 8));
        root.addView(status, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        list = new ListView(ctx);
        list.setDivider(null);
        list.setDividerHeight(0);
        list.setBackgroundColor(Ui.BG);
        list.setClipToPadding(false);
        list.setPadding(0, 0, 0, Ui.dp(ctx, 8));
        adapter = new FavAdapter();
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, position, id) -> {
            if (position >= 0 && position < rows.size()) {
                Fx.tick();
                call(rows.get(position)[1]);
            }
        });
        list.setOnItemLongClickListener((parent, view, position, id) -> {
            if (position < 0 || position >= rows.size()) {
                return false;
            }
            String number = rows.get(position)[1];
            Store.toggleFavourite(ctx, number);
            Toast.makeText(ctx, "اتشالت من المفضلة", Toast.LENGTH_SHORT).show();
            load();
            return true;
        });
        root.addView(list, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
    }

    public View getView() {
        return root;
    }

    public void load() {
        if (loading) {
            return;
        }
        loading = true;
        new Thread(() -> {
            List<String[]> found = new ArrayList<>();
            for (String[] fav : Store.favourites(ctx)) {
                String name = nameOf(fav[1]);
                found.add(new String[]{name == null ? "" : name, fav[1]});
            }
            final List<String[]> ready = found;
            handler.post(() -> {
                loading = false;
                rows.clear();
                rows.addAll(ready);
                adapter.notifyDataSetChanged();
                if (rows.isEmpty()) {
                    status.setText("مفيش مفضلة لسه.\nاضغط مطولاً على مكالمة في السجل أو على جهة اتصال واختار «إضافة للمفضلة».");
                } else {
                    status.setText(rows.size() + " في المفضلة");
                }
            });
        }, "favourites-load").start();
    }

    private String nameOf(String number) {
        if (TextUtils.isEmpty(number)
                || ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CONTACTS)
                != PackageManager.PERMISSION_GRANTED) {
            return null;
        }
        try {
            Uri uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                    Uri.encode(number));
            String[] projection = {ContactsContract.PhoneLookup.DISPLAY_NAME};
            try (Cursor c = ctx.getContentResolver().query(uri, projection, null, null, null)) {
                if (c != null && c.moveToFirst()) {
                    return c.getString(0);
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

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

    private class FavAdapter extends BaseAdapter {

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
            LinearLayout card;
            if (convertView == null) {
                card = new LinearLayout(ctx);
                card.setOrientation(LinearLayout.HORIZONTAL);
                card.setGravity(Gravity.CENTER_VERTICAL);
                card.setPadding(Ui.dp(ctx, 14), Ui.dp(ctx, 12), Ui.dp(ctx, 14), Ui.dp(ctx, 12));
                card.setLayoutParams(new AbsListView.LayoutParams(
                        AbsListView.LayoutParams.MATCH_PARENT,
                        AbsListView.LayoutParams.WRAP_CONTENT));

                ImageView star = new ImageView(ctx);
                star.setImageDrawable(Glyphs.make(Glyphs.STAR, Ui.NEON));
                LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                        Ui.dp(ctx, 18), Ui.dp(ctx, 18));
                slp.setMarginEnd(Ui.dp(ctx, 12));
                star.setLayoutParams(slp);
                card.addView(star);

                LinearLayout texts = new LinearLayout(ctx);
                texts.setOrientation(LinearLayout.VERTICAL);
                texts.setGravity(Gravity.CENTER_VERTICAL);
                texts.setLayoutParams(new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

                TextView name = Ui.label(ctx, "", 16, Ui.TEXT);
                name.setId(ID_NAME);
                name.setSingleLine(true);
                name.setEllipsize(TextUtils.TruncateAt.END);
                name.setGravity(Gravity.RIGHT);
                name.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
                name.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);

                TextView number = Ui.label(ctx, "", 12, Ui.DIM);
                number.setId(ID_NUMBER);
                number.setSingleLine(true);
                number.setGravity(Gravity.RIGHT);
                number.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
                number.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);

                texts.addView(name);
                texts.addView(number);
                card.addView(texts);
            } else {
                card = (LinearLayout) convertView;
            }

            String[] row = rows.get(position);
            boolean hasName = !row[0].isEmpty();
            TextView name = card.findViewById(ID_NAME);
            TextView number = card.findViewById(ID_NUMBER);
            name.setText(hasName ? row[0] : row[1]);
            number.setText(row[1]);
            number.setVisibility(hasName ? View.VISIBLE : View.GONE);
            card.setBackground(Ui.touchable(ctx, Ui.CARD,
                    Ui.alpha(Ui.NEON, 0x66), 18));
            return card;
        }
    }
}
