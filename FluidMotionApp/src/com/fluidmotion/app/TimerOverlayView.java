package com.fluidmotion.app;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class TimerOverlayView extends FrameLayout {
    public interface Callbacks {
        void onExitToHome();
        void onBackdropSelected(String presetName);
        void onTimerPulse();
    }

    private final Context ctx;
    private final Callbacks cb;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private boolean isStopwatch = false;
    private boolean running = false;
    private boolean focusHidden = false;
    private int breathMode = 0; // 0=Off, 1=Box 4-4-4-4, 2=Calm 4-7-8
    private String activeBackdrop = "Midnight Zen";

    // Timer state
    private long timerDurationMs = 5 * 60 * 1000L;
    private long timerRemainingMs = 5 * 60 * 1000L;
    private long lastTickMs = 0L;

    // Stopwatch state
    private long swElapsedMs = 0L;
    private final List<String> laps = new ArrayList<>();

    // UI elements
    private final TextView timeText;
    private final TextView breathLabel;
    private final RingView ringView;
    private final TextView tabTimer;
    private final TextView tabStopwatch;
    private final TextView startPauseBtn;
    private final TextView auxBtn;
    private final LinearLayout controlsWrap;
    private final LinearLayout presetDurRow;
    private final LinearLayout lapList;
    private final ScrollView lapScroll;
    private final LinearLayout backdropRow;
    private final TextView topHint;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            long now = System.currentTimeMillis();
            if (running) {
                long dt = Math.max(0L, Math.min(250L, now - lastTickMs));
                lastTickMs = now;
                if (isStopwatch) {
                    swElapsedMs += dt;
                } else {
                    timerRemainingMs -= dt;
                    if (timerRemainingMs <= 0L) {
                        timerRemainingMs = 0L;
                        running = false;
                        Haptics.chime();
                        playCalmChime();
                        cb.onTimerPulse();
                        updateStartBtn();
                    }
                }
            } else {
                lastTickMs = now;
            }
            updateDisplay();
            handler.postDelayed(this, 40L);
        }
    };

    public TimerOverlayView(Context ctx, Callbacks cb) {
        super(ctx);
        this.ctx = ctx;
        this.cb = cb;
        setBackgroundColor(0x3803050B); // Ultra-subtle dim so calming fluid shines softly behind

        LinearLayout main = new LinearLayout(ctx);
        main.setOrientation(LinearLayout.VERTICAL);
        main.setGravity(Gravity.CENTER_HORIZONTAL);
        main.setPadding(dp(18), dp(8), dp(18), dp(10));
        addView(main, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // Top Bar: Home | Timer/Stopwatch Segmented | Hide UI
        LinearLayout topBar = new LinearLayout(ctx);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);

        TextView homeBtn = makePill("‹", 0x1EEFECE4, 0xFFEAE7DF, v -> {
            Haptics.soft(v);
            stop();
            cb.onExitToHome();
        });
        topBar.addView(homeBtn);

        LinearLayout seg = new LinearLayout(ctx);
        seg.setOrientation(LinearLayout.HORIZONTAL);
        seg.setPadding(dp(3), dp(3), dp(3), dp(3));
        GradientDrawable segBg = new GradientDrawable();
        segBg.setColor(0x400E1015);
        segBg.setCornerRadius(dp(18));
        segBg.setStroke(dp(1), 0x22EFECE4);
        seg.setBackground(segBg);

        tabTimer = makePill("Timer", 0xFFE8E4DA, 0xFF141518, v -> { Haptics.tick(v); switchMode(false); });
        tabStopwatch = makePill("Stopwatch", 0x00000000, 0xFFC5C2B9, v -> { Haptics.tick(v); switchMode(true); });
        seg.addView(tabTimer);
        seg.addView(tabStopwatch);

        FrameLayout centerWrap = new FrameLayout(ctx);
        LayoutParams segLp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        segLp.gravity = Gravity.CENTER;
        centerWrap.addView(seg, segLp);
        topBar.addView(centerWrap, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView focusBtn = makePill("Quiet", 0x1EEFECE4, 0xFFD9D5CC, v -> { Haptics.soft(v); setFocusHidden(!focusHidden); });
        topBar.addView(focusBtn);
        main.addView(topBar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        topHint = new TextView(ctx);
        topHint.setText("Tap clock to toggle controls");
        topHint.setTextColor(0x70EFECE4);
        topHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        topHint.setVisibility(GONE);
        topHint.setPadding(0, dp(8), 0, 0);
        main.addView(topHint);

        // Center Clock Ring
        FrameLayout clockBox = new FrameLayout(ctx);
        clockBox.setOnClickListener(v -> {
            if (focusHidden) setFocusHidden(false);
            else cb.onTimerPulse();
        });
        int ringSz = Math.min(dp(265), Math.round(ctx.getResources().getDisplayMetrics().widthPixels * 0.72f));
        LinearLayout.LayoutParams cbLp = new LinearLayout.LayoutParams(ringSz, ringSz);
        cbLp.topMargin = dp(20);
        cbLp.bottomMargin = dp(12);

        ringView = new RingView(ctx);
        clockBox.addView(ringView, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        LinearLayout centerTexts = new LinearLayout(ctx);
        centerTexts.setOrientation(LinearLayout.VERTICAL);
        centerTexts.setGravity(Gravity.CENTER);
        timeText = new TextView(ctx);
        timeText.setText("05:00");
        timeText.setTextColor(0xFFF3F0E8);
        timeText.setTypeface(android.graphics.Typeface.create(android.graphics.Typeface.SERIF, android.graphics.Typeface.NORMAL));
        timeText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 48);
        timeText.setFontFeatureSettings("tnum");
        centerTexts.addView(timeText);

        breathLabel = new TextView(ctx);
        breathLabel.setText("stillness");
        breathLabel.setTextColor(0xFFAFA99E);
        breathLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        breathLabel.setLetterSpacing(0.08f);
        breathLabel.setPadding(0, dp(4), 0, 0);
        centerTexts.addView(breathLabel);
        clockBox.addView(centerTexts, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        main.addView(clockBox, cbLp);

        // Collapsible controls area
        controlsWrap = new LinearLayout(ctx);
        controlsWrap.setOrientation(LinearLayout.VERTICAL);
        controlsWrap.setGravity(Gravity.CENTER_HORIZONTAL);
        main.addView(controlsWrap, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        // Timer quick durations
        HorizontalScrollView durScroll = new HorizontalScrollView(ctx);
        durScroll.setHorizontalScrollBarEnabled(false);
        presetDurRow = new LinearLayout(ctx);
        presetDurRow.setOrientation(LinearLayout.HORIZONTAL);
        presetDurRow.setGravity(Gravity.CENTER_VERTICAL);
        int[] mins = {1, 3, 5, 10, 15, 25, 45};
        for (int m : mins) {
            final int mm = m;
            TextView p = makePill(m + "m", 0x18EFECE4, 0xFFEAE7DF, v -> {
                timerDurationMs = mm * 60_000L;
                timerRemainingMs = timerDurationMs;
                running = false;
                updateStartBtn();
                updateDisplay();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = dp(4); lp.rightMargin = dp(4);
            presetDurRow.addView(p, lp);
        }
        TextView customDur = makePill("Custom", 0x22EFECE4, 0xFFEAE7DF, v -> { Haptics.soft(v); promptCustomMinutes(); });
        presetDurRow.addView(customDur);
        durScroll.addView(presetDurRow);
        LinearLayout.LayoutParams dsLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        dsLp.bottomMargin = dp(14);
        controlsWrap.addView(durScroll, dsLp);

        // Action Buttons Row: Reset | Start/Pause | +1m / Lap
        LinearLayout btns = new LinearLayout(ctx);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        btns.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        bLp.bottomMargin = dp(12);

        TextView resetBtn = makeActionBtn("Reset", 0x1CEFECE4, 0xFFD9D5CC, v -> {
            Haptics.soft(v);
            running = false;
            if (isStopwatch) {
                swElapsedMs = 0L;
                laps.clear();
                rebuildLaps();
            } else {
                timerRemainingMs = timerDurationMs;
            }
            updateStartBtn();
            updateDisplay();
        });
        startPauseBtn = makeActionBtn("Start", 0xFFE8E4DA, 0xFF141518, v -> {
            Haptics.firm(v);
            if (!isStopwatch && timerRemainingMs <= 0L) timerRemainingMs = timerDurationMs;
            running = !running;
            lastTickMs = System.currentTimeMillis();
            updateStartBtn();
            cb.onTimerPulse();
        });
        auxBtn = makeActionBtn("+1 min", 0x1CEFECE4, 0xFFE5E2D9, v -> {
            Haptics.tick(v);
            if (isStopwatch) {
                laps.add(0, String.format(Locale.US, "Lap %d   •   %s", laps.size() + 1, formatMs(swElapsedMs, true)));
                rebuildLaps();
            } else {
                timerDurationMs += 60_000L;
                timerRemainingMs += 60_000L;
                updateDisplay();
            }
        });
        btns.addView(resetBtn, new LinearLayout.LayoutParams(0, dp(48), 1f));
        btns.addView(new View(ctx), new LinearLayout.LayoutParams(dp(10), 1));
        btns.addView(startPauseBtn, new LinearLayout.LayoutParams(0, dp(48), 1.3f));
        btns.addView(new View(ctx), new LinearLayout.LayoutParams(dp(10), 1));
        btns.addView(auxBtn, new LinearLayout.LayoutParams(0, dp(48), 1f));
        controlsWrap.addView(btns, bLp);

        // Breathing pacer toggle pill
        final TextView breathBtn = makePill("Breath: Off", 0x1AEFECE4, 0xFFCBC8BF, null);
        breathBtn.setOnClickListener(v -> {
            Haptics.tick(v);
            breathMode = (breathMode + 1) % 3;
            String lbl = breathMode == 0 ? "Breath: Off"
                    : (breathMode == 1 ? "Breath: 4-4-4-4" : "Breath: 4-7-8");
            breathBtn.setText(lbl);
        });
        LinearLayout.LayoutParams brLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        brLp.bottomMargin = dp(10);
        controlsWrap.addView(breathBtn, brLp);

        // Stopwatch Lap list (clean fixed max height, no competing weight!)
        lapScroll = new ScrollView(ctx);
        lapScroll.setVerticalScrollBarEnabled(false);
        lapScroll.setVisibility(GONE);
        lapList = new LinearLayout(ctx);
        lapList.setOrientation(LinearLayout.VERTICAL);
        lapScroll.addView(lapList);
        LinearLayout.LayoutParams lsLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(105));
        lsLp.bottomMargin = dp(8);
        controlsWrap.addView(lapScroll, lsLp);

        // Backdrop selector strip
        TextView bgHdr = new TextView(ctx);
        bgHdr.setText("BACKDROP");
        bgHdr.setTextColor(0x88ACA9A0);
        bgHdr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        bgHdr.setLetterSpacing(0.14f);
        bgHdr.setPadding(0, dp(4), 0, dp(6));
        controlsWrap.addView(bgHdr);

        HorizontalScrollView bdScroll = new HorizontalScrollView(ctx);
        bdScroll.setHorizontalScrollBarEnabled(false);
        backdropRow = new LinearLayout(ctx);
        backdropRow.setOrientation(LinearLayout.HORIZONTAL);
        bdScroll.addView(backdropRow);
        rebuildBackdropRow();
        controlsWrap.addView(bdScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
    }

    public void startLoop() {
        lastTickMs = System.currentTimeMillis();
        handler.removeCallbacks(ticker);
        handler.post(ticker);
        cb.onBackdropSelected(activeBackdrop);
    }

    public void stop() {
        handler.removeCallbacks(ticker);
    }

    private void switchMode(boolean sw) {
        isStopwatch = sw;
        running = false;
        updateTabStyles();
        presetDurRow.setVisibility(sw ? GONE : VISIBLE);
        lapScroll.setVisibility(sw ? VISIBLE : GONE);
        auxBtn.setText(sw ? "Lap" : "+1 min");
        updateStartBtn();
        updateDisplay();
    }

    private void updateTabStyles() {
        setPillColor(tabTimer, !isStopwatch ? 0xFFE8E4DA : 0x00000000, !isStopwatch ? 0xFF141518 : 0xFFC5C2B9);
        setPillColor(tabStopwatch, isStopwatch ? 0xFFE8E4DA : 0x00000000, isStopwatch ? 0xFF141518 : 0xFFC5C2B9);
    }

    private void updateStartBtn() {
        startPauseBtn.setText(running ? "Pause" : "Start");
        setPillColor(startPauseBtn, running ? 0x40EFECE4 : 0xFFE8E4DA, running ? 0xFFF3F0E8 : 0xFF141518);
    }

    private void setFocusHidden(boolean hide) {
        focusHidden = hide;
        controlsWrap.setVisibility(hide ? GONE : VISIBLE);
        topHint.setVisibility(hide ? VISIBLE : GONE);
    }

    private void rebuildBackdropRow() {
        backdropRow.removeAllViews();
        String[] names = {"Midnight Zen", "Ocean", "Aurora Silk", "Bioluminescent", "Obsidian Gold", "Stardust"};
        String[] labels = {"Zen", "Ocean", "Aurora", "Abyss", "Gold", "Particles"};
        for (int i = 0; i < names.length; i++) {
            final String nm = names[i];
            boolean sel = nm.equals(activeBackdrop);
            TextView p = makePill(labels[i], sel ? 0xFFE8E4DA : 0x18EFECE4, sel ? 0xFF141518 : 0xFFD4D1C8, v -> {
                Haptics.tick(v);
                activeBackdrop = nm;
                cb.onBackdropSelected(nm);
                rebuildBackdropRow();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = dp(4); lp.rightMargin = dp(4);
            backdropRow.addView(p, lp);
        }
    }

    private void rebuildLaps() {
        lapList.removeAllViews();
        for (String s : laps) {
            TextView tv = new TextView(ctx);
            tv.setText(s);
            tv.setTextColor(0xFFCFCBC2);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            tv.setFontFeatureSettings("tnum");
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(dp(8), dp(6), dp(8), dp(6));
            lapList.addView(tv);
        }
    }

    private void promptCustomMinutes() {
        EditText in = new EditText(ctx);
        in.setInputType(InputType.TYPE_CLASS_NUMBER);
        in.setHint("Minutes (e.g. 20)");
        in.setTextColor(0xFFEFECE4);
        in.setHintTextColor(0xFF8A96AE);
        LinearLayout wrap = new LinearLayout(ctx);
        wrap.setPadding(dp(18), dp(8), dp(18), dp(4));
        wrap.addView(in, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        new AlertDialog.Builder(ctx, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("Custom Timer")
                .setView(wrap)
                .setPositiveButton("Set", (d, w) -> {
                    try {
                        int m = Integer.parseInt(in.getText().toString().trim());
                        if (m > 0 && m <= 240) {
                            timerDurationMs = m * 60_000L;
                            timerRemainingMs = timerDurationMs;
                            running = false;
                            updateStartBtn();
                            updateDisplay();
                        }
                    } catch (Exception ignored) {}
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void updateDisplay() {
        if (isStopwatch) {
            timeText.setText(formatMs(swElapsedMs, true));
            timeText.setTextSize(TypedValue.COMPLEX_UNIT_SP, swElapsedMs >= 3600_000L ? 34 : 42);
            ringView.progress = (swElapsedMs % 60_000L) / 60_000f;
        } else {
            timeText.setText(formatMs(timerRemainingMs, false));
            timeText.setTextSize(TypedValue.COMPLEX_UNIT_SP, timerRemainingMs >= 3600_000L ? 38 : 50);
            ringView.progress = timerDurationMs > 0 ? Math.max(0f, Math.min(1f, timerRemainingMs / (float) timerDurationMs)) : 0f;
        }

        // Breathing guide animation
        if (breathMode > 0) {
            long now = System.currentTimeMillis();
            if (breathMode == 1) { // Box 4-4-4-4
                float p = (now % 16000L) / 1000f;
                if (p < 4f) { breathLabel.setText("Inhale…"); ringView.breathScale = 0.88f + 0.12f * (p / 4f); }
                else if (p < 8f) { breathLabel.setText("Hold"); ringView.breathScale = 1.0f; }
                else if (p < 12f) { breathLabel.setText("Exhale…"); ringView.breathScale = 1.0f - 0.12f * ((p - 8f) / 4f); }
                else { breathLabel.setText("Hold"); ringView.breathScale = 0.88f; }
            } else { // 4-7-8
                float p = (now % 19000L) / 1000f;
                if (p < 4f) { breathLabel.setText("Inhale…"); ringView.breathScale = 0.88f + 0.12f * (p / 4f); }
                else if (p < 11f) { breathLabel.setText("Hold gently"); ringView.breathScale = 1.0f; }
                else { breathLabel.setText("Exhale slowly…"); ringView.breathScale = 1.0f - 0.12f * ((p - 11f) / 8f); }
            }
        } else {
            breathLabel.setText(running ? (isStopwatch ? "Counting" : "Focusing") : (isStopwatch ? "Stopwatch" : "Calm Timer"));
            ringView.breathScale = 1.0f;
        }
        ringView.invalidate();
    }

    private String formatMs(long ms, boolean showTenths) {
        long totalSec = Math.max(0L, ms / 1000L);
        long h = totalSec / 3600L;
        long m = (totalSec % 3600L) / 60L;
        long s = totalSec % 60L;
        if (showTenths) {
            long cs = (ms % 1000L) / 10L;
            if (h > 0) return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
            return String.format(Locale.US, "%02d:%02d.%02d", m, s, cs);
        } else {
            if (h > 0) return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
            return String.format(Locale.US, "%02d:%02d", m, s);
        }
    }

    private void playCalmChime() {
        new Thread(() -> {
            try {
                int sr = 22050;
                int dur = sr * 2;
                short[] pcm = new short[dur];
                for (int i = 0; i < dur; i++) {
                    double t = i / (double) sr;
                    double env = Math.exp(-t * 2.2) * Math.min(1.0, t * 40.0);
                    double sig = Math.sin(2.0 * Math.PI * 528.0 * t) * 0.6
                            + Math.sin(2.0 * Math.PI * 1056.0 * t) * 0.25
                            + Math.sin(2.0 * Math.PI * 792.0 * t) * 0.15;
                    pcm[i] = (short) (sig * env * 14000.0);
                }
                AudioTrack track = new AudioTrack.Builder()
                        .setAudioAttributes(new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                .build())
                        .setAudioFormat(new AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(sr)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                .build())
                        .setBufferSizeInBytes(pcm.length * 2)
                        .setTransferMode(AudioTrack.MODE_STATIC)
                        .build();
                track.write(pcm, 0, pcm.length);
                track.play();
                Thread.sleep(2100);
                track.release();
            } catch (Throwable ignored) {}
        }, "FluidiaChime").start();
    }

    private static class RingView extends View {
        float progress = 1f;
        float breathScale = 1f;
        final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF rect = new RectF();

        RingView(Context ctx) {
            super(ctx);
            trackPaint.setStyle(Paint.Style.STROKE);
            trackPaint.setColor(0x22EFECE4);
            trackPaint.setStrokeWidth(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 2.5f, ctx.getResources().getDisplayMetrics()));
            arcPaint.setStyle(Paint.Style.STROKE);
            arcPaint.setColor(0xDCE8E4DA);
            arcPaint.setStrokeCap(Paint.Cap.ROUND);
            arcPaint.setStrokeWidth(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 3.0f, ctx.getResources().getDisplayMetrics()));
            glowPaint.setStyle(Paint.Style.FILL);
            glowPaint.setColor(0x100E1015);
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            float cx = w * 0.5f, cy = h * 0.5f;
            float r = Math.min(w, h) * 0.44f * breathScale;
            c.drawCircle(cx, cy, r, glowPaint);
            rect.set(cx - r, cy - r, cx + r, cy + r);
            c.drawArc(rect, 0f, 360f, false, trackPaint);
            c.drawArc(rect, -90f, progress * 360f, false, arcPaint);
        }
    }

    private TextView makePill(String txt, int bgCol, int fgCol, OnClickListener l) {
        TextView tv = new TextView(ctx);
        tv.setText(txt);
        tv.setTextColor(fgCol);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tv.getPaint().setFakeBoldText(true);
        tv.setPadding(dp(14), dp(8), dp(14), dp(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(bgCol);
        bg.setCornerRadius(dp(16));
        tv.setBackground(bg);
        if (l != null) tv.setOnClickListener(l);
        return tv;
    }

    private void setPillColor(TextView tv, int bgCol, int fgCol) {
        tv.setTextColor(fgCol);
        GradientDrawable bg = (GradientDrawable) tv.getBackground();
        bg.setColor(bgCol);
    }

    private TextView makeActionBtn(String txt, int bgCol, int fgCol, OnClickListener l) {
        TextView tv = new TextView(ctx);
        tv.setText(txt);
        tv.setTextColor(fgCol);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        tv.getPaint().setFakeBoldText(true);
        tv.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(bgCol);
        bg.setCornerRadius(dp(24));
        tv.setBackground(bg);
        tv.setOnClickListener(l);
        return tv;
    }

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, ctx.getResources().getDisplayMetrics()));
    }
}
