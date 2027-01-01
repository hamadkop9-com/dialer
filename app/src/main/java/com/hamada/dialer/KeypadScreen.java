package com.hamada.dialer;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.CallLog;
import android.provider.ContactsContract;
import android.telecom.PhoneAccount;
import android.telecom.PhoneAccountHandle;
import android.telecom.TelecomManager;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Keypad screen with live search.
 *
 * The big card on top shows the number being typed; as soon as there is
 * something to look for, a results list opens under it. Contacts and the call
 * log are read once in the background into memory, and each keystroke only
 * filters that list (after a short debounce), so typing never touches the
 * database.
 *
 * With an empty field the card keeps its old look: an empty panel with the
 * "اكتب رقم" hint and no list.
 */
public class KeypadScreen {

    private static final int SEARCH_DELAY_MS = 150;
    private static final int MAX_RESULTS = 60;
    private static final int MAX_CALLS = 600;

    private static final int ID_ICON = 1;
    private static final int ID_NAME = 2;
    private static final int ID_NUMBER = 3;

    private final Context ctx;
    private final LinearLayout root;
    private final LinearLayout displayBlock;
    private final TextView display;
    private final TextView hint;
    private final EditText nameSearch;
    private final LinearLayout keypadBlock;
    private final TextView emptyView;
    private final ListView results;
    private final ResultAdapter adapter;
    private final StringBuilder typed = new StringBuilder();
    private final Handler handler = new Handler(Looper.getMainLooper());

    /** Everything searchable, loaded once (main thread only). */
    private final List<Entry> entries = new ArrayList<>();
    /** What the list shows right now (main thread only). */
    private final List<Entry> hits = new ArrayList<>();
    /** One entry per SIM; only used when the phone really has more than one. */
    private final List<PhoneAccountHandle> accounts = new ArrayList<>();
    private final LinearLayout simBar;
    private int selectedAccount = 0;
    private boolean loadingAccounts = false;

    private boolean loading = false;
    private boolean reloadWanted = false;
    private boolean dataReady = false;

    private final Runnable searchTask = this::runSearch;

    public KeypadScreen(Context ctx) {
        this.ctx = ctx;
        root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        int p = Ui.dp(ctx, 12);
        root.setPadding(p, p, p, p);

        // Name search sits on its own thin line at the very top. Keeping it out
        // of the number card is what stops the soft keyboard from squeezing the
        // card and the last keypad row off the screen.
        LinearLayout searchRow = new LinearLayout(ctx);
        searchRow.setOrientation(LinearLayout.HORIZONTAL);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams searchRowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        searchRowLp.bottomMargin = Ui.dp(ctx, 8);

        nameSearch = new EditText(ctx);
        nameSearch.setHint("ابحث بالاسم");
        nameSearch.setHintTextColor(Ui.DIM);
        nameSearch.setTextColor(Ui.TEXT);
        nameSearch.setTextSize(14);
        nameSearch.setSingleLine(true);
        nameSearch.setInputType(InputType.TYPE_CLASS_TEXT);
        nameSearch.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        nameSearch.setBackground(Ui.glow(ctx, Ui.CARD_INNER, Ui.alpha(Ui.NEON, 0x88), 14, 1f));
        nameSearch.setPadding(Ui.dp(ctx, 14), Ui.dp(ctx, 8), Ui.dp(ctx, 14), Ui.dp(ctx, 8));
        nameSearch.setGravity(Gravity.RIGHT);
        nameSearch.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        nameSearch.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        nameSearch.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
                scheduleSearch();
                updateKeypadVisibility();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
        nameSearch.setOnFocusChangeListener((v, hasFocus) -> updateKeypadVisibility());
        nameSearch.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                hideKeyboard();
                return true;
            }
            return false;
        });
        searchRow.addView(nameSearch);

        TextView clearSearch = Ui.label(ctx, "✕", 16, Ui.DIM);
        clearSearch.setGravity(Gravity.CENTER);
        clearSearch.setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 6), Ui.dp(ctx, 2), Ui.dp(ctx, 6));
        clearSearch.setOnClickListener(v -> {
            nameSearch.setText("");
            hideKeyboard();
        });
        searchRow.addView(clearSearch);
        root.addView(searchRow, searchRowLp);

        LinearLayout displayCard = new LinearLayout(ctx);
        displayCard.setOrientation(LinearLayout.VERTICAL);
        displayCard.setGravity(Gravity.CENTER);
        displayCard.setBackground(Ui.round(ctx, Ui.CARD, Ui.NEON, 20));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        dlp.setMargins(0, Ui.dp(ctx, 4), 0, Ui.dp(ctx, 12));
        displayCard.setLayoutParams(dlp);

        // Number + hint sit in their own block: it fills the card when the field
        // is empty (the old look) and shrinks to the top when results are shown.
        displayBlock = new LinearLayout(ctx);
        displayBlock.setOrientation(LinearLayout.VERTICAL);
        displayBlock.setGravity(Gravity.CENTER);
        displayBlock.setPadding(Ui.dp(ctx, 8), Ui.dp(ctx, 14), Ui.dp(ctx, 8), Ui.dp(ctx, 6));
        displayBlock.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        display = Ui.label(ctx, "", 34, Ui.TEXT);
        display.setGravity(Gravity.CENTER);
        display.setSingleLine(true);
        display.setEllipsize(TextUtils.TruncateAt.START);

        hint = Ui.label(ctx, "اكتب رقم", 12, Ui.DIM);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, Ui.dp(ctx, 6), 0, 0);

        displayBlock.addView(display);
        displayBlock.addView(hint);
        displayCard.addView(displayBlock);

        emptyView = Ui.label(ctx, "مفيش نتايج", 12, Ui.DIM);
        emptyView.setGravity(Gravity.CENTER);
        emptyView.setPadding(0, Ui.dp(ctx, 12), 0, Ui.dp(ctx, 12));
        emptyView.setVisibility(View.GONE);
        displayCard.addView(emptyView);

        results = new ListView(ctx);
        results.setVisibility(View.GONE);
        results.setBackgroundColor(0x00000000);
        results.setDivider(new ColorDrawable(0x00000000));
        results.setDividerHeight(Ui.dp(ctx, 6));
        results.setSelector(new ColorDrawable(0x00000000));
        results.setClipToPadding(false);
        results.setPadding(Ui.dp(ctx, 4), 0, Ui.dp(ctx, 4), Ui.dp(ctx, 6));
        results.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        adapter = new ResultAdapter();
        results.setAdapter(adapter);
        results.setOnItemClickListener((parent, view, position, id) -> {
            if (position >= 0 && position < hits.size()) {
                Fx.tick();
                call(hits.get(position).number);
            }
        });
        displayCard.addView(results);

        root.addView(displayCard);

        // SIM picker: stays hidden unless the phone exposes more than one line.
        simBar = new LinearLayout(ctx);
        simBar.setOrientation(LinearLayout.HORIZONTAL);
        simBar.setGravity(Gravity.CENTER_VERTICAL);
        simBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams simLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        simLp.setMargins(Ui.dp(ctx, 4), 0, Ui.dp(ctx, 4), Ui.dp(ctx, 4));
        root.addView(simBar, simLp);

        String[][] keys = {
                {"1", ""}, {"2", "ABC"}, {"3", "DEF"},
                {"4", "GHI"}, {"5", "JKL"}, {"6", "MNO"},
                {"7", "PQRS"}, {"8", "TUV"}, {"9", "WXYZ"},
                {"*", ""}, {"0", "+"}, {"#", ""}
        };

        // The grid reads 1-2-3 from left to right even though the screen is RTL:
        // each row is pinned to LTR so the digits are not mirrored, while the
        // rest of the keypad (display card, bottom row) keeps the screen direction.
        // The whole grid lives in one block so it can step aside as a unit while
        // the name search has the keyboard.
        keypadBlock = new LinearLayout(ctx);
        keypadBlock.setOrientation(LinearLayout.VERTICAL);
        for (int r = 0; r < 4; r++) {
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            for (int c = 0; c < 3; c++) {
                row.addView(keyCell(keys[r * 3 + c][0], keys[r * 3 + c][1]));
            }
            keypadBlock.addView(row);
        }
        root.addView(keypadBlock, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout bottom = new LinearLayout(ctx);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setPadding(0, Ui.dp(ctx, 12), 0, 0);

        TextView back = Ui.button(ctx, "⌫", 20, Ui.TEXT, Ui.CARD, Ui.NEON);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        blp.setMargins(0, 0, Ui.dp(ctx, 10), 0);
        back.setLayoutParams(blp);
        back.setOnClickListener(v -> {
            Fx.tick();
            backspace();
        });

        TextView call = Ui.button(ctx, "اتصال", 18, Ui.BG, Ui.GREEN, 0);
        call.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 2f));
        call.setOnClickListener(v -> {
            Fx.tick();
            placeCall();
        });

        bottom.addView(back);
        bottom.addView(call);
        root.addView(bottom);

        refresh();
        loadAccounts();
    }

    private View keyCell(String digit, String sub) {
        LinearLayout cell = new LinearLayout(ctx);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER);
        cell.setBackground(Ui.touchable(ctx, Ui.CARD, Ui.NEON, 22));
        cell.setPadding(0, Ui.dp(ctx, 16), 0, Ui.dp(ctx, 16));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        int m = Ui.dp(ctx, 6);
        lp.setMargins(m, m, m, m);
        cell.setLayoutParams(lp);

        TextView d = Ui.label(ctx, digit, 27, Ui.TEXT);
        d.setGravity(Gravity.CENTER);
        TextView s = Ui.label(ctx, sub, 9, Ui.NEON);
        s.setGravity(Gravity.CENTER);

        cell.addView(d);
        cell.addView(s);
        cell.setOnClickListener(v -> {
            if (digit.length() > 0) {
                Fx.digit(digit.charAt(0));
            }
            append(digit);
        });
        return cell;
    }

    public View getView() {
        return root;
    }

    public void setNumber(String number) {
        typed.setLength(0);
        if (number != null) {
            typed.append(number);
        }
        refreshDisplay();
    }

    /**
     * Re-reads contacts and the call log in the background and folds the result
     * into the in-memory list. Safe to call on every visit to the screen.
     */
    public void refresh() {
        loadAccounts();
        if (loading) {
            reloadWanted = true;
            return;
        }
        loading = true;
        new Thread(() -> {
            List<Entry> loaded;
            try {
                loaded = readEntries();
            } catch (Throwable t) {
                loaded = new ArrayList<>();
            }
            final List<Entry> ready = loaded;
            handler.post(() -> {
                loading = false;
                dataReady = true;
                entries.clear();
                entries.addAll(ready);
                if (typed.length() > 0) {
                    scheduleSearch();
                }
                if (reloadWanted) {
                    reloadWanted = false;
                    refresh();
                }
            });
        }, "keypad-search").start();
    }

    // ---- loading ------------------------------------------------------------

    private List<Entry> readEntries() {
        Map<String, Entry> merged = new LinkedHashMap<>();

        if (allowed(Manifest.permission.READ_CONTACTS)) {
            String[] projection = {
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER
            };
            try (Cursor c = ctx.getContentResolver().query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI, projection,
                    null, null,
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC")) {
                if (c != null) {
                    int nName = c.getColumnIndexOrThrow(
                            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME);
                    int nNumber = c.getColumnIndexOrThrow(
                            ContactsContract.CommonDataKinds.Phone.NUMBER);
                    while (c.moveToNext()) {
                        Entry e = new Entry(c.getString(nName), c.getString(nNumber), -1, 0);
                        if (e.digits.isEmpty()) {
                            continue;
                        }
                        Entry old = merged.get(e.digits);
                        if (old == null || old.name.isEmpty()) {
                            merged.put(e.digits, e);
                        }
                    }
                }
            } catch (Exception ignored) {
                // Permission pulled away or provider missing: search the log only.
            }
        }

        if (allowed(Manifest.permission.READ_CALL_LOG)) {
            String[] projection = {
                    CallLog.Calls.NUMBER,
                    CallLog.Calls.CACHED_NAME,
                    CallLog.Calls.TYPE,
                    CallLog.Calls.DATE
            };
            try (Cursor c = ctx.getContentResolver().query(CallLog.Calls.CONTENT_URI,
                    projection, null, null, CallLog.Calls.DATE + " DESC")) {
                if (c != null) {
                    int nNumber = c.getColumnIndexOrThrow(CallLog.Calls.NUMBER);
                    int nName = c.getColumnIndexOrThrow(CallLog.Calls.CACHED_NAME);
                    int nType = c.getColumnIndexOrThrow(CallLog.Calls.TYPE);
                    int nDate = c.getColumnIndexOrThrow(CallLog.Calls.DATE);
                    int seen = 0;
                    while (c.moveToNext() && seen < MAX_CALLS) {
                        seen++;
                        Entry call = new Entry(c.getString(nName), c.getString(nNumber),
                                c.getInt(nType), c.getLong(nDate));
                        if (call.digits.isEmpty()) {
                            continue;
                        }
                        Entry old = merged.get(call.digits);
                        if (old == null) {
                            merged.put(call.digits, call);
                        } else if (old.callType < 0) {
                            // Keep the contact's name, but remember the newest call.
                            merged.put(call.digits, new Entry(old.name, old.number,
                                    call.callType, call.when));
                        }
                    }
                }
            } catch (Exception ignored) {
                // No call log access: contacts alone still search fine.
            }
        }

        return new ArrayList<>(merged.values());
    }

    // ---- search -------------------------------------------------------------

    /**
     * While the name field has the keyboard (focused, or holding text) the grid
     * is hidden, so the number card and the results always have the whole
     * screen. As soon as the field is closed or emptied the grid comes back.
     */
    private void updateKeypadVisibility() {
        if (keypadBlock == null) {
            return;
        }
        boolean searching = nameSearch.hasFocus()
                || !nameSearch.getText().toString().trim().isEmpty();
        keypadBlock.setVisibility(searching ? View.GONE : View.VISIBLE);
    }

    private void hideKeyboard() {
        try {
            InputMethodManager imm = (InputMethodManager)
                    ctx.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.hideSoftInputFromWindow(nameSearch.getWindowToken(), 0);
            }
        } catch (Exception ignored) {
        }
        nameSearch.clearFocus();
        updateKeypadVisibility();
    }

    private void scheduleSearch() {
        handler.removeCallbacks(searchTask);
        if (typed.length() == 0 && nameText().isEmpty()) {
            runSearch();
            return;
        }
        handler.postDelayed(searchTask, SEARCH_DELAY_MS);
    }

    private String nameText() {
        return nameSearch.getText().toString().trim().toLowerCase(Locale.ROOT);
    }

    private void runSearch() {
        hits.clear();
        String text = nameText();
        String digits = digitsOf(typed.toString());
        boolean byName = !text.isEmpty();
        boolean byNumber = !digits.isEmpty();
        if (!byName && !byNumber) {
            showResults(false);
            return;
        }

        List<Hit> found = new ArrayList<>();
        for (Entry e : entries) {
            int nameRank = byName ? rankName(e, text) : -1;
            int numberRank = byNumber ? rankNumber(e, digits) : -1;
            if (byName && nameRank < 0) {
                continue;
            }
            if (byNumber && numberRank < 0) {
                continue;
            }
            int rank;
            if (byName && byNumber) {
                rank = Math.min(nameRank, numberRank);
            } else {
                rank = byName ? nameRank : numberRank;
            }
            found.add(new Hit(e, rank));
        }
        Collections.sort(found, (a, b) -> {
            if (a.rank != b.rank) {
                return a.rank - b.rank;
            }
            if (a.entry.when != b.entry.when) {
                return a.entry.when > b.entry.when ? -1 : 1;
            }
            return a.entry.name.compareTo(b.entry.name);
        });
        for (int i = 0; i < found.size() && i < MAX_RESULTS; i++) {
            hits.add(found.get(i).entry);
        }
        showResults(true);
    }

    /** 0 = name starts with the text, 2 = the name contains it, -1 = no match. */
    private static int rankName(Entry e, String text) {
        if (e.nameLower.isEmpty()) {
            return -1;
        }
        if (e.nameLower.startsWith(text)) {
            return 0;
        }
        if (e.nameLower.contains(text)) {
            return 2;
        }
        return -1;
    }

    /** 0 = same number, 1 = starts with / same last seven digits, 3 = contains. */
    private static int rankNumber(Entry e, String digits) {
        if (digits.isEmpty()) {
            return -1;
        }
        if (e.digits.equals(digits)) {
            return 0;
        }
        if (digits.length() >= 7) {
            return e.digits.endsWith(digits.substring(digits.length() - 7)) ? 1 : -1;
        }
        if (e.digits.startsWith(digits)) {
            return 1;
        }
        if (e.digits.contains(digits)) {
            return 3;
        }
        return -1;
    }

    private void showResults(boolean hasQuery) {
        adapter.notifyDataSetChanged();

        LinearLayout.LayoutParams lp =
                (LinearLayout.LayoutParams) displayBlock.getLayoutParams();
        if (hasQuery) {
            lp.height = LinearLayout.LayoutParams.WRAP_CONTENT;
            lp.weight = 0f;
        } else {
            lp.height = 0;
            lp.weight = 1f;
        }
        displayBlock.setLayoutParams(lp);

        boolean visible = hasQuery && !hits.isEmpty();
        results.setVisibility(visible ? View.VISIBLE : View.GONE);
        boolean noHits = hasQuery && dataReady && hits.isEmpty();
        emptyView.setText(noHits ? "مفيش نتايج" : "");
        emptyView.setVisibility(noHits ? View.VISIBLE : View.GONE);
    }

    // ---- typing -------------------------------------------------------------

    private void append(String d) {
        if (typed.length() >= 20) {
            return;
        }
        typed.append(d);
        refreshDisplay();
    }

    private void backspace() {
        if (typed.length() > 0) {
            typed.deleteCharAt(typed.length() - 1);
        }
        refreshDisplay();
    }

    private void refreshDisplay() {
        display.setText(typed.toString());
        hint.setText(typed.length() == 0 ? "اكتب رقم" : "");
        scheduleSearch();
    }

    // ---- calling ------------------------------------------------------------

    private void placeCall() {
        String num = typed.toString().trim();
        if (num.isEmpty()) {
            hint.setText("اكتب رقم الأول");
            return;
        }
        if (!allowed(Manifest.permission.CALL_PHONE)) {
            hint.setText("محتاج صلاحية إجراء المكالمات");
            return;
        }
        dial(num, Intent.ACTION_CALL);
    }

    /** Tapping a result calls straight away (dial screen only without permission). */
    private void call(String number) {
        if (TextUtils.isEmpty(number)) {
            return;
        }
        dial(number, allowed(Manifest.permission.CALL_PHONE)
                ? Intent.ACTION_CALL : Intent.ACTION_DIAL);
    }

    private void dial(String number, String action) {
        if (Intent.ACTION_CALL.equals(action) && placeOnSelectedAccount(number)) {
            return;
        }
        try {
            Intent i = new Intent(action, Uri.parse("tel:" + Uri.encode(number)));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
        } catch (Exception e) {
            hint.setText("مش قادر أطلب: " + e.getMessage());
        }
    }

    // ---- helpers ------------------------------------------------------------

    // ---- SIM choice ---------------------------------------------------------

    private void loadAccounts() {
        if (loadingAccounts) {
            return;
        }
        loadingAccounts = true;
        new Thread(() -> {
            List<PhoneAccountHandle> found = new ArrayList<>();
            try {
                TelecomManager tm =
                        (TelecomManager) ctx.getSystemService(Context.TELECOM_SERVICE);
                if (tm != null) {
                    List<PhoneAccountHandle> list = tm.getCallCapablePhoneAccounts();
                    if (list != null) {
                        found.addAll(list);
                    }
                }
            } catch (Throwable ignored) {
                // No permission or no telephony: keep the single-line behaviour.
            }
            final List<PhoneAccountHandle> ready = found;
            handler.post(() -> {
                loadingAccounts = false;
                applyAccounts(ready);
            });
        }, "sim-accounts").start();
    }

    private void applyAccounts(List<PhoneAccountHandle> found) {
        accounts.clear();
        accounts.addAll(found);
        simBar.removeAllViews();
        if (accounts.size() < 2) {
            simBar.setVisibility(View.GONE);
            return;
        }
        if (selectedAccount >= accounts.size()) {
            selectedAccount = 0;
        }
        for (int i = 0; i < accounts.size(); i++) {
            final int index = i;
            TextView chip = Ui.label(ctx, accountLabel(accounts.get(i), i), 12, Ui.DIM);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 7), Ui.dp(ctx, 12), Ui.dp(ctx, 7));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            int m = Ui.dp(ctx, 4);
            lp.setMargins(m, 0, m, 0);
            chip.setLayoutParams(lp);
            chip.setOnClickListener(v -> {
                selectedAccount = index;
                Fx.tick();
                paintSims();
            });
            simBar.addView(chip);
        }
        simBar.setVisibility(View.VISIBLE);
        paintSims();
    }

    private void paintSims() {
        for (int i = 0; i < simBar.getChildCount(); i++) {
            View child = simBar.getChildAt(i);
            if (!(child instanceof TextView)) {
                continue;
            }
            TextView chip = (TextView) child;
            boolean active = i == selectedAccount;
            chip.setBackground(active
                    ? Ui.glow(ctx, Ui.alpha(Ui.NEON, 0x1A), Ui.NEON, 12, 1f)
                    : Ui.round(ctx, 0x00000000, Ui.alpha(Ui.DIM, 0x55), 12));
            chip.setTextColor(active ? Ui.NEON : Ui.DIM);
            chip.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        }
    }

    private String accountLabel(PhoneAccountHandle handle, int index) {
        try {
            TelecomManager tm = (TelecomManager) ctx.getSystemService(Context.TELECOM_SERVICE);
            if (tm != null) {
                PhoneAccount account = tm.getPhoneAccount(handle);
                if (account != null && account.getLabel() != null) {
                    String label = account.getLabel().toString().trim();
                    if (!label.isEmpty()) {
                        return label;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return "شريحة " + (index + 1);
    }

    /** The chosen SIM, or null when there is only one line (the system decides). */
    private PhoneAccountHandle selectedHandle() {
        if (accounts.size() < 2) {
            return null;
        }
        int i = Math.max(0, Math.min(selectedAccount, accounts.size() - 1));
        return accounts.get(i);
    }

    private boolean placeOnSelectedAccount(String number) {
        PhoneAccountHandle handle = selectedHandle();
        if (handle == null) {
            return false;
        }
        try {
            TelecomManager tm = (TelecomManager) ctx.getSystemService(Context.TELECOM_SERVICE);
            if (tm == null) {
                return false;
            }
            Bundle extras = new Bundle();
            extras.putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, handle);
            tm.placeCall(Uri.parse("tel:" + Uri.encode(number)), extras);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private boolean allowed(String permission) {
        return ContextCompat.checkSelfPermission(ctx, permission)
                == PackageManager.PERMISSION_GRANTED;
    }

    /**
     * Digits only, with the +20 / 0020 / 0 prefixes removed so the same number
     * written in different ways compares equal.
     */
    static String digitsOf(String raw) {
        if (raw == null) {
            return "";
        }
        StringBuilder b = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if (ch >= '0' && ch <= '9') {
                b.append(ch);
            }
        }
        String d = b.toString();
        if (d.startsWith("00")) {
            d = d.substring(2);
        }
        if (d.startsWith("20") && d.length() > 9) {
            d = d.substring(2);
        }
        if (d.startsWith("0") && d.length() > 7) {
            d = d.substring(1);
        }
        return d;
    }

    private static int colorFor(int type) {
        if (type < 0) {
            return Ui.NEON;
        }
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

    private static String glyphFor(int type) {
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

    private static final class Entry {
        final String name;
        final String number;
        final String digits;
        final String nameLower;
        final int callType;
        final long when;

        Entry(String name, String number, int callType, long when) {
            this.name = name == null ? "" : name.trim();
            this.number = number == null ? "" : number.trim();
            this.digits = digitsOf(this.number);
            this.nameLower = this.name.toLowerCase(Locale.ROOT);
            this.callType = callType;
            this.when = when;
        }
    }

    private static final class Hit {
        final Entry entry;
        final int rank;

        Hit(Entry entry, int rank) {
            this.entry = entry;
            this.rank = rank;
        }
    }

    private class ResultAdapter extends BaseAdapter {

        @Override
        public int getCount() {
            return hits.size();
        }

        @Override
        public Object getItem(int position) {
            return hits.get(position);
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
                card.setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 9), Ui.dp(ctx, 12), Ui.dp(ctx, 9));
                card.setLayoutParams(new AbsListView.LayoutParams(
                        AbsListView.LayoutParams.MATCH_PARENT,
                        AbsListView.LayoutParams.WRAP_CONTENT));

                ImageView icon = new ImageView(ctx);
                icon.setId(ID_ICON);
                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                        Ui.dp(ctx, 20), Ui.dp(ctx, 20));
                ilp.setMarginEnd(Ui.dp(ctx, 10));
                icon.setLayoutParams(ilp);
                card.addView(icon);

                LinearLayout texts = new LinearLayout(ctx);
                texts.setOrientation(LinearLayout.VERTICAL);
                texts.setGravity(Gravity.CENTER_VERTICAL);
                texts.setLayoutParams(new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

                TextView name = Ui.label(ctx, "", 15, Ui.TEXT);
                name.setId(ID_NAME);
                name.setSingleLine(true);
                name.setEllipsize(TextUtils.TruncateAt.END);
                name.setGravity(Gravity.RIGHT);
                name.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
                name.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);

                TextView number = Ui.label(ctx, "", 12, Ui.DIM);
                number.setId(ID_NUMBER);
                number.setSingleLine(true);
                number.setEllipsize(TextUtils.TruncateAt.END);
                number.setGravity(Gravity.RIGHT);
                number.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
                number.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);

                texts.addView(name);
                texts.addView(number);
                card.addView(texts);
            } else {
                card = (LinearLayout) convertView;
            }

            Entry e = hits.get(position);
            boolean hasName = !e.name.isEmpty();
            int color = colorFor(e.callType);

            TextView name = card.findViewById(ID_NAME);
            TextView number = card.findViewById(ID_NUMBER);
            ImageView icon = card.findViewById(ID_ICON);

            name.setText(hasName ? e.name : e.number);
            number.setText(e.number);
            number.setVisibility(hasName ? View.VISIBLE : View.GONE);

            if (e.callType >= 0) {
                icon.setVisibility(View.VISIBLE);
                icon.setImageDrawable(Glyphs.make(glyphFor(e.callType), color));
            } else {
                // A saved contact: no call icon, but keep the text column aligned.
                icon.setVisibility(View.INVISIBLE);
            }

            card.setBackground(Ui.touchable(ctx, Ui.CARD_INNER,
                    Ui.alpha(color, 0x55), 16));
            return card;
        }
    }
}
