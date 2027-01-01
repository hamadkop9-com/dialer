package com.hamada.dialer;

import android.content.Context;
import android.media.AudioManager;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * «تشخيص التحديث»: what the update check actually did, on the screen.
 *
 * Every probe of {@link UpdateChecker} is listed with its URL, HTTP code or
 * exception, how long it took and the tag it read, followed by the decision.
 * The last result is kept in SharedPreferences, so it is still there when the
 * screen is opened again, and «افحص دلوقتي» runs the whole thing again off the
 * main thread.
 */
public class UpdateDiagScreen {

    interface Closer {
        void close();
    }

    private final Context ctx;
    private final LinearLayout root;
    private final LinearLayout column;
    private final ScrollView scroll;
    private final Closer closer;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean checking = false;

    public UpdateDiagScreen(Context ctx, Closer closer) {
        this.ctx = ctx;
        this.closer = closer;

        root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        root.setVisibility(View.GONE);

        LinearLayout topBar = new LinearLayout(ctx);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(Ui.dp(ctx, 10), Ui.dp(ctx, 8), Ui.dp(ctx, 10), Ui.dp(ctx, 8));

        ImageView back = new ImageView(ctx);
        back.setImageDrawable(Glyphs.make(Glyphs.BACK, Ui.NEON));
        back.setLayoutParams(new LinearLayout.LayoutParams(
                Ui.dp(ctx, 34), Ui.dp(ctx, 34)));
        back.setBackground(Ui.round(ctx, Ui.CARD_INNER, Ui.alpha(Ui.NEON, 0x77), 17));
        back.setPadding(Ui.dp(ctx, 7), Ui.dp(ctx, 7), Ui.dp(ctx, 7), Ui.dp(ctx, 7));
        back.setOnClickListener(v -> {
            Fx.tick();
            hide();
        });

        TextView title = Ui.label(ctx, "تشخيص", 16, Ui.TEXT);
        title.setGravity(Gravity.RIGHT);
        title.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        title.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        title.setPadding(Ui.dp(ctx, 10), 0, 0, 0);

        topBar.addView(title);
        topBar.addView(back);
        root.addView(topBar);

        scroll = new ScrollView(ctx);
        scroll.setFillViewport(true);
        column = new LinearLayout(ctx);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(Ui.dp(ctx, 12), 0, Ui.dp(ctx, 12), Ui.dp(ctx, 24));
        scroll.addView(column, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT,
                ScrollView.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
    }

    public View getView() {
        return root;
    }

    public boolean isShowing() {
        return root.getVisibility() == View.VISIBLE;
    }

    /** Opens the screen: the stored result first, then a fresh check. */
    public void show() {
        root.setVisibility(View.VISIBLE);
        scroll.scrollTo(0, 0);
        render();
        runCheck();
    }

    public void hide() {
        root.setVisibility(View.GONE);
        if (closer != null) {
            closer.close();
        }
    }

    private void runCheck() {
        if (checking) {
            return;
        }
        checking = true;
        render();
        UpdateChecker.diagnoseAsync(ctx, () -> {
            checking = false;
            if (root.getVisibility() == View.VISIBLE) {
                render();
            }
        });
    }

    // ---- painting -----------------------------------------------------------

    private void render() {
        column.removeAllViews();

        UpdateChecker.Report report = UpdateChecker.lastReport(ctx);

        column.addView(installedCard(report));
        column.addView(ringerCard());

        TextView action = Ui.label(ctx, checking ? "بيفحص..." : "افحص دلوقتي", 14,
                checking ? Ui.DIM : Ui.GREEN);
        action.setGravity(Gravity.CENTER);
        action.setBackground(Ui.glow(ctx, Ui.CARD_INNER,
                Ui.alpha(checking ? Ui.DIM : Ui.GREEN, 0xAA), 16, 1f));
        action.setPadding(0, Ui.dp(ctx, 12), 0, Ui.dp(ctx, 12));
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        alp.topMargin = Ui.dp(ctx, 10);
        action.setLayoutParams(alp);
        if (!checking) {
            action.setOnClickListener(v -> {
                Fx.tick();
                runCheck();
            });
        }
        column.addView(action);

        if (report == null) {
            column.addView(note("مفيش نتيجة محفوظة لسه — دوس «افحص دلوقتي»."));
            return;
        }

        TextView when = Ui.label(ctx, "آخر فحص: " + time(report.at)
                + (checking ? " — بيفحص من جديد..." : ""), 11, Ui.DIM);
        when.setGravity(Gravity.RIGHT);
        when.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        when.setPadding(Ui.dp(ctx, 4), Ui.dp(ctx, 10), Ui.dp(ctx, 4), Ui.dp(ctx, 6));
        column.addView(when);

        if (report.probes.isEmpty()) {
            column.addView(note("الفحص ماسجّلش أي محاولة."));
        }
        for (UpdateChecker.Probe probe : report.probes) {
            column.addView(probeCard(probe));
        }
        column.addView(decisionCard(report));
    }

    private View installedCard(UpdateChecker.Report report) {
        String name = report == null || TextUtils.isEmpty(report.installedName)
                ? installedName() : report.installedName;
        int code = report == null || report.installedCode == 0
                ? installedCode() : report.installedCode;

        LinearLayout card = card(Ui.NEON);
        TextView head = Ui.label(ctx, "النسخة المثبتة", 11, Ui.DIM);
        head.setGravity(Gravity.RIGHT);
        head.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);

        String clean = UpdateChecker.clean(name);
        TextView value = Ui.label(ctx,
                (clean.isEmpty() ? "؟" : clean) + "  (versionCode " + code + ")",
                18, Ui.TEXT);
        value.setGravity(Gravity.RIGHT);
        value.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        value.setTextDirection(View.TEXT_DIRECTION_LTR);
        value.setPadding(0, Ui.dp(ctx, 4), 0, 0);

        card.addView(head);
        card.addView(value);

        // The raw versionName, so the cleaning is visible with the eye.
        if (!clean.equals(name)) {
            TextView raw = Ui.label(ctx, "الخام: " + name, 11, Ui.DIM);
            raw.setGravity(Gravity.RIGHT);
            raw.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
            raw.setTextDirection(View.TEXT_DIRECTION_LTR);
            raw.setPadding(0, Ui.dp(ctx, 2), 0, 0);
            card.addView(raw);
        }
        return card;
    }

    /**
     * The ringtone the app will play for an incoming call, and the state of the
     * ring stream right now: a silent phone or a zero ring volume is the first
     * thing to rule out when a call does not ring.
     */
    private View ringerCard() {
        AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        int mode = am == null ? -1 : am.getRingerMode();
        int volume = am == null ? -1 : am.getStreamVolume(AudioManager.STREAM_RING);
        int max = am == null ? -1 : am.getStreamMaxVolume(AudioManager.STREAM_RING);

        String modeText;
        if (mode == AudioManager.RINGER_MODE_SILENT) {
            modeText = "صامت — مفيش رن ولا اهتزاز";
        } else if (mode == AudioManager.RINGER_MODE_VIBRATE) {
            modeText = "اهتزاز بس — مفيش صوت";
        } else if (mode == AudioManager.RINGER_MODE_NORMAL) {
            modeText = "عادي";
        } else {
            modeText = "؟";
        }

        int color = (mode == AudioManager.RINGER_MODE_NORMAL && volume > 0)
                ? Ui.GREEN : Ui.RED;
        LinearLayout card = card(color);

        TextView title = Ui.label(ctx, "الرن", 11, Ui.DIM);
        title.setGravity(Gravity.RIGHT);
        title.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);

        TextView name = Ui.label(ctx, ringtoneName(), 15, Ui.TEXT);
        name.setGravity(Gravity.RIGHT);
        name.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        name.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        name.setPadding(0, Ui.dp(ctx, 4), 0, 0);

        TextView state = Ui.label(ctx, modeText + " · الصوت " + volume + "/" + max
                + (IncomingRinger.isRinging() ? " · بيرن دلوقتي" : ""), 12, color);
        state.setGravity(Gravity.RIGHT);
        state.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        state.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        state.setPadding(0, Ui.dp(ctx, 4), 0, 0);

        card.addView(title);
        card.addView(name);
        card.addView(state);
        return card;
    }

    private String ringtoneName() {
        try {
            Uri uri = RingtoneManager.getActualDefaultRingtoneUri(ctx,
                    RingtoneManager.TYPE_RINGTONE);
            if (uri == null) {
                return "مفيش رن افتراضي متسجل";
            }
            android.media.Ringtone r = RingtoneManager.getRingtone(ctx, uri);
            if (r != null) {
                String title = r.getTitle(ctx);
                if (!TextUtils.isEmpty(title)) {
                    return title;
                }
            }
            return uri.toString();
        } catch (Throwable t) {
            return "مش قادر أقرأ الرن (" + t.getClass().getSimpleName() + ")";
        }
    }

    private View probeCard(UpdateChecker.Probe probe) {
        boolean ok = probe.ok();
        int color = ok ? Ui.GREEN : Ui.RED;
        LinearLayout card = card(color);

        TextView title = Ui.label(ctx, sourceLabel(probe.source), 15, color);
        title.setGravity(Gravity.RIGHT);
        title.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);

        TextView url = Ui.label(ctx, probe.url, 11, Ui.DIM);
        url.setGravity(Gravity.RIGHT);
        url.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        url.setTextDirection(View.TEXT_DIRECTION_LTR);
        url.setPadding(0, Ui.dp(ctx, 4), 0, 0);

        String status;
        if (!probe.error.isEmpty()) {
            status = "فشل: " + probe.error;
        } else if (probe.code > 0) {
            status = "HTTP " + probe.code + " · " + probe.millis + " ms";
        } else {
            status = probe.millis + " ms";
        }
        TextView statusView = Ui.label(ctx, status, 12,
                probe.error.isEmpty() ? Ui.TEXT : Ui.RED);
        statusView.setGravity(Gravity.RIGHT);
        statusView.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        statusView.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        statusView.setPadding(0, Ui.dp(ctx, 6), 0, 0);

        card.addView(title);
        card.addView(url);
        card.addView(statusView);

        if (!probe.detail.isEmpty()) {
            TextView detail = Ui.label(ctx, probe.detail, 11, Ui.DIM);
            detail.setGravity(Gravity.RIGHT);
            detail.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
            detail.setTextDirection(View.TEXT_DIRECTION_LTR);
            detail.setPadding(0, Ui.dp(ctx, 4), 0, 0);
            card.addView(detail);
        }
        return card;
    }

    private View decisionCard(UpdateChecker.Report report) {
        int color = "update".equals(report.decision) ? Ui.GREEN
                : ("none".equals(report.decision) ? Ui.NEON : Ui.RED);
        LinearLayout card = card(color);

        TextView title = Ui.label(ctx, "القرار", 11, Ui.DIM);
        title.setGravity(Gravity.RIGHT);
        title.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);

        String latest = TextUtils.isEmpty(report.latest) ? "—" : report.latest;
        TextView latestView = Ui.label(ctx, "الأحدث (منضف): " + latest, 16, Ui.TEXT);
        latestView.setGravity(Gravity.RIGHT);
        latestView.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        latestView.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        latestView.setPadding(0, Ui.dp(ctx, 4), 0, 0);

        // The tag exactly as GitHub returned it, next to the cleaned version.
        String raw = report.latestRaw;
        TextView rawView = null;
        if (!TextUtils.isEmpty(raw) && !raw.equals(latest)) {
            rawView = Ui.label(ctx, "الخام: " + raw, 11, Ui.DIM);
            rawView.setGravity(Gravity.RIGHT);
            rawView.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
            rawView.setTextDirection(View.TEXT_DIRECTION_LTR);
            rawView.setPadding(0, Ui.dp(ctx, 2), 0, 0);
        }

        TextView decision = Ui.label(ctx, decisionLabel(report.decision), 14, color);
        decision.setGravity(Gravity.RIGHT);
        decision.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        decision.setPadding(0, Ui.dp(ctx, 6), 0, 0);

        card.addView(title);
        card.addView(latestView);
        if (rawView != null) {
            card.addView(rawView);
        }
        card.addView(decision);

        if (!TextUtils.isEmpty(report.error)) {
            TextView error = Ui.label(ctx, report.error, 11, Ui.RED);
            error.setGravity(Gravity.RIGHT);
            error.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
            error.setTextDirection(View.TEXT_DIRECTION_LTR);
            error.setPadding(0, Ui.dp(ctx, 6), 0, 0);
            card.addView(error);
        }
        if (!TextUtils.isEmpty(report.downloadUrl)) {
            TextView link = Ui.label(ctx, report.downloadUrl, 10, Ui.DIM);
            link.setGravity(Gravity.RIGHT);
            link.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
            link.setTextDirection(View.TEXT_DIRECTION_LTR);
            link.setPadding(0, Ui.dp(ctx, 6), 0, 0);
            card.addView(link);
        }
        return card;
    }

    private LinearLayout card(int color) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Ui.glow(ctx, Ui.CARD, color, 18, 1.1f));
        int p = Ui.dp(ctx, 14);
        card.setPadding(p, p, p, p);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, Ui.dp(ctx, 5), 0, Ui.dp(ctx, 5));
        card.setLayoutParams(lp);
        return card;
    }

    private TextView note(String text) {
        TextView t = Ui.label(ctx, text, 12, Ui.DIM);
        t.setGravity(Gravity.RIGHT);
        t.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        t.setPadding(Ui.dp(ctx, 4), Ui.dp(ctx, 10), Ui.dp(ctx, 4), Ui.dp(ctx, 10));
        return t;
    }

    private static String sourceLabel(String source) {
        if ("redirect".equals(source)) {
            return "١) إعادة التوجيه — releases/latest";
        }
        if ("api".equals(source)) {
            return "٢) GitHub API";
        }
        if ("feed".equals(source)) {
            return "٣) ملف الـ releases (atom)";
        }
        return source == null ? "?" : source;
    }

    private static String decisionLabel(String decision) {
        if ("update".equals(decision)) {
            return "فيه تحديث — المفروض الديالوج يظهر";
        }
        if ("none".equals(decision)) {
            return "مفيش تحديث — النسخة المثبتة هي الأحدث";
        }
        return "فشل — كل المصادر ماردّتش";
    }

    private static String time(long millis) {
        if (millis <= 0) {
            return "—";
        }
        return new SimpleDateFormat("dd/MM HH:mm:ss", Locale.US).format(new Date(millis));
    }

    private String installedName() {
        try {
            String v = ctx.getPackageManager()
                    .getPackageInfo(ctx.getPackageName(), 0).versionName;
            return v == null ? "؟" : v;
        } catch (Exception e) {
            return "؟";
        }
    }

    private int installedCode() {
        try {
            return ctx.getPackageManager()
                    .getPackageInfo(ctx.getPackageName(), 0).versionCode;
        } catch (Exception e) {
            return 0;
        }
    }
}
