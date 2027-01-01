package com.hamada.dialer;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.ContactsContract;
import android.telephony.SmsManager;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.AbsListView;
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
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The messages tab: SMS conversations grouped by thread, read from the system
 * SMS store, and sending through SmsManager.
 *
 * The app is deliberately NOT the default SMS app: it never declares the
 * SMS_DELIVER receiver and never asks for the SMS role, so the user's own
 * messaging app keeps receiving their messages. This screen only reads and
 * sends.
 *
 * Because it is not the default app, a message it sends is shown locally but is
 * not written to the system store by the framework, so it can disappear from the
 * thread after the conversation is reopened.
 */
public class MessagesScreen {

    private static final Uri SMS = Uri.parse("content://sms");
    private static final int MAX_CONVERSATIONS = 200;
    private static final int MAX_MESSAGES = 500;

    private final Context ctx;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final FrameLayout root;
    private final LinearLayout listPane;
    private final LinearLayout threadPane;
    private final TextView status;
    private final ListView conversationList;
    private final TextView threadTitle;
    private final ListView messageList;
    private final EditText composer;

    private final List<Conversation> conversations = new ArrayList<>();
    private final ConversationAdapter conversationAdapter;
    private final List<Message> messages = new ArrayList<>();
    private final MessageAdapter messageAdapter;
    private final Map<String, String> nameCache = new HashMap<>();

    private String openAddress = "";
    private long openThreadId = -1;
    private boolean loading = false;

    private static final class Conversation {
        final long id;
        final String address;
        final String snippet;
        final long date;
        String name = "";

        Conversation(long id, String address, String snippet, long date) {
            this.id = id;
            this.address = address == null ? "" : address;
            this.snippet = snippet == null ? "" : snippet;
            this.date = date;
        }
    }

    private static final class Message {
        final String body;
        final long date;
        final boolean outgoing;

        Message(String body, long date, boolean outgoing) {
            this.body = body;
            this.date = date;
            this.outgoing = outgoing;
        }
    }

    public MessagesScreen(Context ctx) {
        this.ctx = ctx;

        root = new FrameLayout(ctx);
        root.setBackgroundColor(Ui.BG);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);

        // ---- conversation list ----
        listPane = new LinearLayout(ctx);
        listPane.setOrientation(LinearLayout.VERTICAL);
        listPane.setBackgroundColor(Ui.BG);

        status = Ui.label(ctx, "", 13, Ui.DIM);
        status.setGravity(Gravity.RIGHT);
        status.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        status.setPadding(Ui.dp(ctx, 16), Ui.dp(ctx, 14), Ui.dp(ctx, 16), Ui.dp(ctx, 8));
        listPane.addView(status, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        conversationList = new ListView(ctx);
        conversationList.setDivider(null);
        conversationList.setDividerHeight(0);
        conversationList.setBackgroundColor(Ui.BG);
        conversationList.setClipToPadding(false);
        conversationList.setPadding(0, 0, 0, Ui.dp(ctx, 8));
        conversationAdapter = new ConversationAdapter();
        conversationList.setAdapter(conversationAdapter);
        conversationList.setOnItemClickListener((parent, view, position, id) -> {
            if (position >= 0 && position < conversations.size()) {
                Fx.tick();
                open(conversations.get(position));
            }
        });
        listPane.addView(conversationList, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(listPane, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        // ---- one conversation ----
        threadPane = new LinearLayout(ctx);
        threadPane.setOrientation(LinearLayout.VERTICAL);
        threadPane.setBackgroundColor(Ui.BG);
        threadPane.setVisibility(View.GONE);

        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 10), Ui.dp(ctx, 12), Ui.dp(ctx, 10));
        header.setBackground(Ui.round(ctx, Ui.SURFACE, Ui.alpha(Ui.NEON, 0x44), 0));

        TextView back = Ui.label(ctx, "رجوع", 13, Ui.NEON);
        back.setPadding(0, Ui.dp(ctx, 6), Ui.dp(ctx, 12), Ui.dp(ctx, 6));
        back.setOnClickListener(v -> goBack());
        header.addView(back);

        threadTitle = Ui.label(ctx, "", 16, Ui.TEXT);
        threadTitle.setTypeface(Typeface.DEFAULT_BOLD);
        threadTitle.setSingleLine(true);
        threadTitle.setGravity(Gravity.RIGHT);
        threadTitle.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        threadTitle.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        threadTitle.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        header.addView(threadTitle);
        threadPane.addView(header, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        messageList = new ListView(ctx);
        messageList.setDivider(null);
        messageList.setDividerHeight(0);
        messageList.setBackgroundColor(Ui.BG);
        messageList.setClipToPadding(false);
        messageList.setPadding(Ui.dp(ctx, 8), Ui.dp(ctx, 8), Ui.dp(ctx, 8), Ui.dp(ctx, 8));
        messageAdapter = new MessageAdapter();
        messageList.setAdapter(messageAdapter);
        threadPane.addView(messageList, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout composerRow = new LinearLayout(ctx);
        composerRow.setOrientation(LinearLayout.HORIZONTAL);
        composerRow.setGravity(Gravity.CENTER_VERTICAL);
        composerRow.setPadding(Ui.dp(ctx, 10), Ui.dp(ctx, 8), Ui.dp(ctx, 10), Ui.dp(ctx, 10));
        composerRow.setBackgroundColor(Ui.SURFACE);

        composer = new EditText(ctx);
        composer.setHint("اكتب رسالة");
        composer.setHintTextColor(Ui.DIM);
        composer.setTextColor(Ui.TEXT);
        composer.setTextSize(14);
        composer.setMaxLines(4);
        composer.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        composer.setImeOptions(EditorInfo.IME_ACTION_SEND);
        composer.setBackground(Ui.glow(ctx, Ui.CARD_INNER, Ui.alpha(Ui.NEON, 0x88), 16, 1f));
        composer.setPadding(Ui.dp(ctx, 14), Ui.dp(ctx, 10), Ui.dp(ctx, 14), Ui.dp(ctx, 10));
        composer.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        composerRow.addView(composer);

        FrameLayout sendBox = new FrameLayout(ctx);
        sendBox.setBackground(Ui.ring(ctx, Ui.GREEN, 1.6f));
        LinearLayout.LayoutParams sendLp = new LinearLayout.LayoutParams(
                Ui.dp(ctx, 48), Ui.dp(ctx, 48));
        sendLp.setMarginStart(Ui.dp(ctx, 8));
        sendBox.setLayoutParams(sendLp);
        ImageView sendIcon = new ImageView(ctx);
        sendIcon.setImageDrawable(Glyphs.make(Glyphs.SEND, Ui.GREEN));
        sendIcon.setLayoutParams(new FrameLayout.LayoutParams(
                Ui.dp(ctx, 20), Ui.dp(ctx, 20), Gravity.CENTER));
        sendBox.addView(sendIcon);
        sendBox.setOnClickListener(v -> {
            Fx.tick();
            send();
        });
        composerRow.addView(sendBox);
        threadPane.addView(composerRow, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        root.addView(threadPane, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
    }

    public View getView() {
        return root;
    }

    /** True when it closed an open conversation, so the system back can stop there. */
    public boolean goBack() {
        if (threadPane.getVisibility() != View.VISIBLE) {
            return false;
        }
        threadPane.setVisibility(View.GONE);
        listPane.setVisibility(View.VISIBLE);
        openThreadId = -1;
        openAddress = "";
        load();
        return true;
    }

    // ---- loading ------------------------------------------------------------

    public void load() {
        if (loading) {
            return;
        }
        if (!allowed(Manifest.permission.READ_SMS)) {
            conversations.clear();
            conversationAdapter.notifyDataSetChanged();
            status.setText("محتاج صلاحية الرسائل عشان أقدر أعرضها");
            return;
        }
        loading = true;
        new Thread(() -> {
            List<Conversation> found = new ArrayList<>();
            try (Cursor c = ctx.getContentResolver().query(SMS,
                    new String[]{"thread_id", "address", "body", "date", "type"},
                    null, null, "date DESC")) {
                if (c != null) {
                    Map<Long, Boolean> seen = new HashMap<>();
                    while (c.moveToNext() && found.size() < MAX_CONVERSATIONS) {
                        long id = c.getLong(0);
                        if (seen.containsKey(id)) {
                            continue; // only the newest message of each thread
                        }
                        seen.put(id, Boolean.TRUE);
                        found.add(new Conversation(id, c.getString(1),
                                c.getString(2), c.getLong(3)));
                    }
                }
            } catch (Exception ignored) {
                // No permission or a broken provider: show what we have.
            }
            for (Conversation conv : found) {
                conv.name = nameOf(conv.address);
            }
            final List<Conversation> ready = found;
            handler.post(() -> {
                loading = false;
                conversations.clear();
                conversations.addAll(ready);
                conversationAdapter.notifyDataSetChanged();
                status.setText(conversations.isEmpty()
                        ? "مفيش رسايل" : conversations.size() + " محادثة");
            });
        }, "sms-conversations").start();
    }

    private void open(Conversation conversation) {
        openThreadId = conversation.id;
        openAddress = conversation.address;
        threadTitle.setText(conversation.name.isEmpty()
                ? conversation.address : conversation.name);
        messages.clear();
        messageAdapter.notifyDataSetChanged();
        listPane.setVisibility(View.GONE);
        threadPane.setVisibility(View.VISIBLE);
        loadMessages(conversation.id);
    }

    private void loadMessages(final long threadId) {
        final String address = openAddress;
        new Thread(() -> {
            List<Message> found = new ArrayList<>();
            try (Cursor c = ctx.getContentResolver().query(SMS,
                    new String[]{"body", "date", "type"},
                    "thread_id = ?", new String[]{String.valueOf(threadId)},
                    "date ASC")) {
                if (c != null) {
                    while (c.moveToNext() && found.size() < MAX_MESSAGES) {
                        String body = c.getString(0);
                        found.add(new Message(body == null ? "" : body,
                                c.getLong(1), c.getInt(2) == 2));
                    }
                }
            } catch (Exception ignored) {
            }
            // Add the copies this app kept of what it sent, since a phone only
            // stores outgoing SMS for the default messaging app.
            for (String[] local : SentSms.forAddress(ctx, address)) {
                long date = 0;
                try {
                    date = Long.parseLong(local[0]);
                } catch (Exception ignored) {
                }
                String body = local[1];
                boolean duplicate = false;
                for (Message m : found) {
                    if (m.outgoing && m.date == date && m.body.equals(body)) {
                        duplicate = true;
                        break;
                    }
                }
                if (!duplicate) {
                    found.add(new Message(body, date, true));
                }
            }
            Collections.sort(found, (a, b) -> Long.compare(a.date, b.date));
            final List<Message> ready = found;
            handler.post(() -> {
                if (threadId != openThreadId) {
                    return; // the user moved to another conversation meanwhile
                }
                messages.clear();
                messages.addAll(ready);
                messageAdapter.notifyDataSetChanged();
                scrollToBottom();
            });
        }, "sms-thread").start();
    }

    private void scrollToBottom() {
        if (messages.isEmpty()) {
            return;
        }
        messageList.post(() -> messageList.setSelection(messages.size() - 1));
    }

    private String nameOf(String address) {
        if (TextUtils.isEmpty(address)
                || !allowed(Manifest.permission.READ_CONTACTS)) {
            return "";
        }
        String cached = nameCache.get(address);
        if (cached != null) {
            return cached;
        }
        String name = "";
        try {
            Uri uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                    Uri.encode(address));
            try (Cursor c = ctx.getContentResolver().query(uri,
                    new String[]{ContactsContract.PhoneLookup.DISPLAY_NAME},
                    null, null, null)) {
                if (c != null && c.moveToFirst()) {
                    String found = c.getString(0);
                    if (found != null) {
                        name = found;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        nameCache.put(address, name);
        return name;
    }

    // ---- sending ------------------------------------------------------------

    private void send() {
        final String text = composer.getText().toString().trim();
        if (text.isEmpty() || openAddress.isEmpty()) {
            return;
        }
        if (!allowed(Manifest.permission.SEND_SMS)) {
            Toast.makeText(ctx, "محتاج صلاحية إرسال الرسايل", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            SmsManager manager = smsManager();
            if (manager == null) {
                Toast.makeText(ctx, "مش قادر أبعت الرسالة", Toast.LENGTH_SHORT).show();
                return;
            }
            ArrayList<String> parts = manager.divideMessage(text);
            manager.sendMultipartTextMessage(openAddress, null, parts, null, null);
            composer.setText("");
            long now = System.currentTimeMillis();
            SentSms.add(ctx, openAddress, text, now);
            messages.add(new Message(text, now, true));
            messageAdapter.notifyDataSetChanged();
            scrollToBottom();
        } catch (Exception e) {
            Toast.makeText(ctx, "الإرسال فشل: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    @SuppressWarnings("deprecation")
    private SmsManager smsManager() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return ctx.getSystemService(SmsManager.class);
        }
        return SmsManager.getDefault();
    }

    private boolean allowed(String permission) {
        return ContextCompat.checkSelfPermission(ctx, permission)
                == PackageManager.PERMISSION_GRANTED;
    }

    private static String stamp(long time) {
        SimpleDateFormat sameDay = new SimpleDateFormat("HH:mm", Locale.US);
        SimpleDateFormat otherDay = new SimpleDateFormat("dd/MM/yy", Locale.US);
        Date date = new Date(time);
        String today = new SimpleDateFormat("yyyyMMdd", Locale.US).format(new Date());
        String that = new SimpleDateFormat("yyyyMMdd", Locale.US).format(date);
        return today.equals(that) ? sameDay.format(date) : otherDay.format(date);
    }

    // ---- adapters -----------------------------------------------------------

    private class ConversationAdapter extends BaseAdapter {

        @Override
        public int getCount() {
            return conversations.size();
        }

        @Override
        public Object getItem(int position) {
            return conversations.get(position);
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

                LinearLayout texts = new LinearLayout(ctx);
                texts.setOrientation(LinearLayout.VERTICAL);
                texts.setGravity(Gravity.CENTER_VERTICAL);
                texts.setLayoutParams(new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

                TextView name = Ui.label(ctx, "", 16, Ui.TEXT);
                name.setId(1);
                name.setSingleLine(true);
                name.setEllipsize(TextUtils.TruncateAt.END);
                name.setGravity(Gravity.RIGHT);
                name.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
                name.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);

                TextView snippet = Ui.label(ctx, "", 12, Ui.DIM);
                snippet.setId(2);
                snippet.setSingleLine(true);
                snippet.setEllipsize(TextUtils.TruncateAt.END);
                snippet.setGravity(Gravity.RIGHT);
                snippet.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
                snippet.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
                snippet.setPadding(0, Ui.dp(ctx, 3), 0, 0);

                texts.addView(name);
                texts.addView(snippet);
                card.addView(texts);

                TextView when = Ui.label(ctx, "", 11, Ui.DIM);
                when.setId(3);
                when.setGravity(Gravity.CENTER);
                when.setPadding(Ui.dp(ctx, 10), 0, 0, 0);
                card.addView(when);
            } else {
                card = (LinearLayout) convertView;
            }

            Conversation c = conversations.get(position);
            ((TextView) card.findViewById(1)).setText(
                    c.name.isEmpty() ? c.address : c.name);
            ((TextView) card.findViewById(2)).setText(c.snippet);
            ((TextView) card.findViewById(3)).setText(stamp(c.date));
            card.setBackground(Ui.touchable(ctx, Ui.CARD, Ui.alpha(Ui.NEON, 0x55), 18));
            return card;
        }
    }

    private class MessageAdapter extends BaseAdapter {

        @Override
        public int getCount() {
            return messages.size();
        }

        @Override
        public Object getItem(int position) {
            return messages.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            Message m = messages.get(position);

            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setLayoutParams(new AbsListView.LayoutParams(
                    AbsListView.LayoutParams.MATCH_PARENT,
                    AbsListView.LayoutParams.WRAP_CONTENT));
            row.setPadding(0, Ui.dp(ctx, 4), 0, Ui.dp(ctx, 4));
            // In an RTL layout the end side is the left one: my own messages sit
            // on the left, the other side on the right.
            row.setGravity(m.outgoing ? Gravity.END : Gravity.START);

            LinearLayout bubble = new LinearLayout(ctx);
            bubble.setOrientation(LinearLayout.VERTICAL);
            bubble.setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 8), Ui.dp(ctx, 12), Ui.dp(ctx, 6));
            bubble.setBackground(m.outgoing
                    ? Ui.round(ctx, Ui.CARD, Ui.alpha(Ui.GREEN, 0x88), 16)
                    : Ui.round(ctx, Ui.CARD_INNER, Ui.alpha(Ui.NEON, 0x66), 16));
            int maxWidth = (int) (ctx.getResources().getDisplayMetrics().widthPixels * 0.78f);
            bubble.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));

            TextView body = Ui.label(ctx, m.body, 14, Ui.TEXT);
            body.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
            body.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
            body.setMaxWidth(maxWidth);
            bubble.addView(body);

            TextView time = Ui.label(ctx, stamp(m.date), 10, Ui.DIM);
            time.setGravity(Gravity.END);
            time.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_END);
            bubble.addView(time);

            row.addView(bubble);
            return row;
        }
    }
}
