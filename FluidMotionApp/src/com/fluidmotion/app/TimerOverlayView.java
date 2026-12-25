package com.fluidmotion.app;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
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
import android.view.animation.DecelerateInterpolator;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Fully rewritten zen Timer & Stopwatch screen with pixel-exact centering:
 * - Full-bleed edge-to-edge radial vignette (never clipped by system bar insets)
 * - FrameLayout top bar so the Timer | Stopwatch segmented pill is mathematically
 *   centered regardless of left/right button widths
 * - Non-clipping watch-face dial (60 hairline ticks, inner ring, breathing halo,
 *   glowing progress arc, luminous tip bead, expanding ripple echoes)
 * - Optically centered serif time readout (includeFontPadding=false, proportional sizing)
 * - Smooth vertical glide to true screen center when entering Quiet mode
 * - Symmetrically centered controls dock with max-width cap for wide screens,
 *   zero-gap Stopwatch lap card, active duration chips, 4 breath cadences,
 *   Chime and Dim toggles, and tappable session intention label.
 *
 * Does not touch simulation physics or renderer code.
 */
public class TimerOverlayView extends FrameLayout {
    public interface Callbacks {
        void onExitToHome();
        void onBackdropSelected(String presetName);
        void onTimerPulse();
    }

    private static final String[] INTENTIONS = {"stillness", "deep focus", "breathe", "rest", "read"};
    private static final int[] PRESET_MINUTES = {1, 3, 5, 10, 15, 25, 45};
    private static final String[] BACKDROP_NAMES = {
            "Midnight Zen", "Ocean", "Aurora Silk", "Bioluminescent", "Obsidian Gold", "Stardust"
    };
    private static final String[] BACKDROP_LABELS = {
            "Zen", "Ocean", "Aurora", "Abyss", "Gold", "Particles"
    };

    private final Context ctx;
    private final Callbacks cb;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final DecelerateInterpolator decel = new DecelerateInterpolator(1.8f);

    private boolean isStopwatch = false;
    private boolean running = false;
    private boolean focusHidden = false;
    private boolean chimeEnabled = true;
    private boolean dimEnabled = true;
    private int breathMode = 0; // 0=Off, 1=4-4-4-4, 2=4-7-8, 3=5-5
    private int intentionIdx = 0;
    private int selectedMinutes = 5;
    private String activeBackdrop = "Midnight Zen";
    private boolean halfwayChimeDone = false;

    private int safeTopPx;
    private int safeBotPx;
    private int ringSizePx;

    // Timer state
    private long timerDurationMs = 5 * 60 * 1000L;
    private long timerRemainingMs = 5 * 60 * 1000L;
    private long lastTickMs = 0L;

    // Stopwatch state
    private long swElapsedMs = 0L;
    private final List<String[]> laps = new ArrayList<>(); // [tag, formattedTime]

    // Layout & UI elements
    private final View vignetteView;
    private final LinearLayout mainLayout;
    private final FrameLayout topBar;
    private final FrameLayout ringStage;
    private final FrameLayout clockBox;
    private RingView ringView;
    private final TextView intentionText;
    private final TextView timeText;
    private final TextView breathLabel;
    private final TextView tabTimer;
    private final TextView tabStopwatch;
    private final TextView focusBtn;
    private final ScrollView controlsScroll;
    private final HorizontalScrollView durScroll;
    private final LinearLayout presetDurRow;
    private final TextView startPauseBtn;
    private final TextView auxBtn;
    private final TextView breathBtn;
    private final TextView chimeBtn;
    private final TextView dimBtn;
    private final LinearLayout lapCard;
    private final TextView lapCountText;
    private final LinearLayout lapList;
    private final LinearLayout backdropRow;
    private final TextView quietHint;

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
                    if (!halfwayChimeDone && timerDurationMs >= 120_000L
                            && timerRemainingMs <= timerDurationMs / 2L && timerRemainingMs > 1000L) {
                        halfwayChimeDone = true;
                        ringView.triggerEcho(0.48f);
                        if (chimeEnabled) playCalmChime(440.0, 0.34f, 1.3f);
                    }
                    if (timerRemainingMs <= 0L) {
                        timerRemainingMs = 0L;
                        running = false;
                        Haptics.chime();
                        ringView.triggerEcho(0.95f);
                        ringView.triggerEcho(0.62f);
                        if (chimeEnabled) playCalmChime(528.0, 0.85f, 2.6f);
                        cb.onTimerPulse();
                        updateStartBtn();
                    }
                }
            } else {
                lastTickMs = now;
            }
            updateDisplay(now);
            handler.postDelayed(this, 33L);
        }
    };

    public TimerOverlayView(Context ctx, Callbacks cb) {
        super(ctx);
        this.ctx = ctx;
        this.cb = cb;

        setClipChildren(false);
        setClipToPadding(false);

        safeTopPx = dp(24);
        safeBotPx = dp(18);

        int screenW = ctx.getResources().getDisplayMetrics().widthPixels;
        int screenH = ctx.getResources().getDisplayMetrics().heightPixels;
        // Ring canvas gets generous padding around baseR so glow + echo ripples never clip
        ringSizePx = Math.min(dp(304), Math.min(Math.round(screenW * 0.84f), Math.round(screenH * 0.42f)));

        Typeface serif = Typeface.create(Typeface.SERIF, Typeface.NORMAL);

        // ── Layer 0: Full-bleed edge-to-edge radial vignette ──────────────────────
        vignetteView = new View(ctx) {
            final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            int lastW = 0, lastH = 0;

            @Override
            protected void onDraw(Canvas c) {
                int w = getWidth(), h = getHeight();
                if (w <= 0 || h <= 0) return;
                if (w != lastW || h != lastH) {
                    lastW = w;
                    lastH = h;
                    float r = Math.max(w, h) * 0.72f;
                    p.setShader(new RadialGradient(
                            w * 0.5f, h * 0.46f, r,
                            new int[]{0x1A04050B, 0x4E04050B, 0xAD04050B},
                            new float[]{0.0f, 0.54f, 1.0f},
                            Shader.TileMode.CLAMP));
                }
                c.drawRect(0, 0, w, h, p);
            }
        };
        vignetteView.setAlpha(dimEnabled ? 1f : 0.24f);
        vignetteView.setOnClickListener(v -> {
            if (focusHidden) {
                Haptics.soft(v);
                setFocusHidden(false);
            }
        });
        addView(vignetteView, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // ── Layer 1: Main vertical layout (safe insets applied here, not on root) ─
        mainLayout = new LinearLayout(ctx);
        mainLayout.setOrientation(LinearLayout.VERTICAL);
        mainLayout.setGravity(Gravity.CENTER_HORIZONTAL);
        mainLayout.setClipChildren(false);
        mainLayout.setClipToPadding(false);
        mainLayout.setPadding(dp(18), safeTopPx, dp(18), safeBotPx);
        addView(mainLayout, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // ── Top Bar: FrameLayout guarantees pixel-exact centered segmented pill ───
        topBar = new FrameLayout(ctx);
        topBar.setClipChildren(false);
        topBar.setClipToPadding(false);

        TextView homeBtn = makeCircleBtn("‹", v -> {
            Haptics.soft(v);
            stop();
            cb.onExitToHome();
        });
        FrameLayout.LayoutParams homeLp = new FrameLayout.LayoutParams(dp(38), dp(38));
        homeLp.gravity = Gravity.START | Gravity.CENTER_VERTICAL;
        topBar.addView(homeBtn, homeLp);

        LinearLayout seg = new LinearLayout(ctx);
        seg.setOrientation(LinearLayout.HORIZONTAL);
        seg.setGravity(Gravity.CENTER);
        seg.setPadding(dp(3), dp(3), dp(3), dp(3));
        GradientDrawable segBg = new GradientDrawable();
        segBg.setColor(0x520E1015);
        segBg.setCornerRadius(dp(20));
        segBg.setStroke(dp(1), 0x22EFECE4);
        seg.setBackground(segBg);

        tabTimer = makeSegTab("Timer", true, v -> {
            Haptics.tick(v);
            switchMode(false);
        });
        tabStopwatch = makeSegTab("Stopwatch", false, v -> {
            Haptics.tick(v);
            switchMode(true);
        });
        seg.addView(tabTimer);
        seg.addView(tabStopwatch);

        FrameLayout.LayoutParams segLp = new FrameLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        segLp.gravity = Gravity.CENTER;
        topBar.addView(seg, segLp);

        focusBtn = makeGlassPill("Quiet", 0x1AEFECE4, 0xFFE5E2D9, v -> {
            Haptics.soft(v);
            setFocusHidden(!focusHidden);
        });
        focusBtn.setMinWidth(dp(58));
        FrameLayout.LayoutParams focusLp = new FrameLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, dp(36));
        focusLp.gravity = Gravity.END | Gravity.CENTER_VERTICAL;
        topBar.addView(focusBtn, focusLp);

        LinearLayout.LayoutParams topBarLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(46));
        topBarLp.bottomMargin = dp(4);
        mainLayout.addView(topBar, topBarLp);

        // ── Center Dial Stage ─────────────────────────────────────────────────────
        ringStage = new FrameLayout(ctx);
        ringStage.setClipChildren(false);
        ringStage.setClipToPadding(false);

        clockBox = new FrameLayout(ctx);
        clockBox.setClipChildren(false);
        clockBox.setClipToPadding(false);
        clockBox.setOnClickListener(v -> {
            Haptics.soft(v);
            ringView.triggerEcho(0.72f);
            if (focusHidden) setFocusHidden(false);
            else cb.onTimerPulse();
        });

        ringView = new RingView(ctx);
        clockBox.addView(ringView, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        LinearLayout centerTexts = new LinearLayout(ctx);
        centerTexts.setOrientation(LinearLayout.VERTICAL);
        centerTexts.setGravity(Gravity.CENTER);
        centerTexts.setPadding(dp(28), dp(28), dp(28), dp(28));

        intentionText = new TextView(ctx);
        intentionText.setText(INTENTIONS[intentionIdx]);
        intentionText.setTextColor(0x94C9C5BC);
        intentionText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        intentionText.setLetterSpacing(0.18f);
        intentionText.setTypeface(serif);
        intentionText.setGravity(Gravity.CENTER);
        intentionText.setTextAlignment(TEXT_ALIGNMENT_CENTER);
        intentionText.setIncludeFontPadding(false);
        intentionText.setPadding(dp(12), dp(6), dp(12), dp(6));
        intentionText.setOnClickListener(v -> {
            Haptics.tick(v);
            intentionIdx = (intentionIdx + 1) % INTENTIONS.length;
            intentionText.animate().alpha(0.25f).setDuration(90)
                    .withEndAction(() -> {
                        intentionText.setText(INTENTIONS[intentionIdx]);
                        intentionText.animate().alpha(1f).setDuration(220).start();
                    }).start();
        });
        LinearLayout.LayoutParams itLp = new LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        itLp.gravity = Gravity.CENTER_HORIZONTAL;
        itLp.bottomMargin = dp(2);
        centerTexts.addView(intentionText, itLp);

        timeText = new TextView(ctx);
        timeText.setText("05:00");
        timeText.setTextColor(0xFFF5F2EB);
        timeText.setTypeface(serif);
        timeText.setFontFeatureSettings("tnum");
        timeText.setGravity(Gravity.CENTER);
        timeText.setTextAlignment(TEXT_ALIGNMENT_CENTER);
        timeText.setIncludeFontPadding(false);
        timeText.setMaxLines(1);
        timeText.setLetterSpacing(0.02f);
        timeText.setShadowLayer(dp(14), 0, 0, 0x30EFECE4);
        LinearLayout.LayoutParams ttLp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        ttLp.gravity = Gravity.CENTER_HORIZONTAL;
        centerTexts.addView(timeText, ttLp);

        breathLabel = new TextView(ctx);
        breathLabel.setText("ready");
        breathLabel.setTextColor(0xB8B5B0A6);
        breathLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        breathLabel.setLetterSpacing(0.14f);
        breathLabel.setGravity(Gravity.CENTER);
        breathLabel.setTextAlignment(TEXT_ALIGNMENT_CENTER);
        breathLabel.setIncludeFontPadding(false);
        LinearLayout.LayoutParams blLp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        blLp.gravity = Gravity.CENTER_HORIZONTAL;
        blLp.topMargin = dp(6);
        centerTexts.addView(breathLabel, blLp);

        LayoutParams ctLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT);
        ctLp.gravity = Gravity.CENTER;
        clockBox.addView(centerTexts, ctLp);

        LayoutParams cbLp = new LayoutParams(ringSizePx, ringSizePx);
        cbLp.gravity = Gravity.CENTER;
        ringStage.addView(clockBox, cbLp);

        LinearLayout.LayoutParams rsLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        mainLayout.addView(ringStage, rsLp);

        // ── Bottom Controls Dock (centered, capped max height & max width) ────────
        final int maxControlsH = Math.round(screenH * 0.47f);
        controlsScroll = new ScrollView(ctx) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                int hMode = MeasureSpec.getMode(heightMeasureSpec);
                int hSize = MeasureSpec.getSize(heightMeasureSpec);
                int capped = (hMode == MeasureSpec.UNSPECIFIED) ? maxControlsH : Math.min(hSize, maxControlsH);
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(capped, MeasureSpec.AT_MOST));
            }
        };
        controlsScroll.setVerticalScrollBarEnabled(false);
        controlsScroll.setOverScrollMode(OVER_SCROLL_IF_CONTENT_SCROLLS);

        // Outer frame centers the max-width column on tablets / wide phones
        FrameLayout controlsCenterFrame = new FrameLayout(ctx);
        int maxDockW = Math.min(dp(420), screenW - dp(36));

        LinearLayout controlsWrap = new LinearLayout(ctx);
        controlsWrap.setOrientation(LinearLayout.VERTICAL);
        controlsWrap.setGravity(Gravity.CENTER_HORIZONTAL);
        controlsWrap.setPadding(0, dp(4), 0, dp(4));

        FrameLayout.LayoutParams cwLp = new FrameLayout.LayoutParams(maxDockW, LayoutParams.WRAP_CONTENT);
        cwLp.gravity = Gravity.CENTER_HORIZONTAL;
        controlsCenterFrame.addView(controlsWrap, cwLp);
        controlsScroll.addView(controlsCenterFrame, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));

        mainLayout.addView(controlsScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // 1. Duration pills (hidden completely in Stopwatch mode)
        durScroll = new HorizontalScrollView(ctx);
        durScroll.setHorizontalScrollBarEnabled(false);
        durScroll.setFillViewport(true);
        presetDurRow = new LinearLayout(ctx);
        presetDurRow.setOrientation(LinearLayout.HORIZONTAL);
        presetDurRow.setGravity(Gravity.CENTER);
        rebuildDurationRow();
        durScroll.addView(presetDurRow, new HorizontalScrollView.LayoutParams(
                HorizontalScrollView.LayoutParams.WRAP_CONTENT, HorizontalScrollView.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams dsLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        dsLp.bottomMargin = dp(12);
        controlsWrap.addView(durScroll, dsLp);

        // 2. Primary Action Row: Reset | Start/Pause | +1 min / Lap
        LinearLayout btns = new LinearLayout(ctx);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        btns.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        bLp.bottomMargin = dp(12);

        TextView resetBtn = makeActionBtn("Reset", 0x1AEFECE4, 0xFFE2DFD6, true, v -> {
            Haptics.soft(v);
            running = false;
            halfwayChimeDone = false;
            if (isStopwatch) {
                swElapsedMs = 0L;
                laps.clear();
                rebuildLaps();
            } else {
                timerRemainingMs = timerDurationMs;
            }
            ringView.triggerEcho(0.38f);
            updateStartBtn();
            updateDisplay(System.currentTimeMillis());
        });
        startPauseBtn = makeActionBtn("Start", 0xFFE8E4DA, 0xFF141518, false, v -> {
            Haptics.firm(v);
            if (!isStopwatch && timerRemainingMs <= 0L) {
                timerRemainingMs = timerDurationMs;
                halfwayChimeDone = false;
            }
            running = !running;
            lastTickMs = System.currentTimeMillis();
            ringView.triggerEcho(running ? 0.85f : 0.45f);
            if (running && chimeEnabled && !isStopwatch) {
                playCalmChime(396.0, 0.24f, 1.1f);
            }
            updateStartBtn();
            cb.onTimerPulse();
        });
        auxBtn = makeActionBtn("+1 min", 0x1AEFECE4, 0xFFE5E2D9, true, v -> {
            Haptics.tick(v);
            if (isStopwatch) {
                String tag = String.format(Locale.US, "Lap %02d", laps.size() + 1);
                laps.add(0, new String[]{tag, formatMs(swElapsedMs, true)});
                rebuildLaps();
                ringView.triggerEcho(0.45f);
            } else {
                timerDurationMs += 60_000L;
                timerRemainingMs += 60_000L;
                selectedMinutes = -1;
                for (int pm : PRESET_MINUTES) {
                    if (timerDurationMs == pm * 60_000L) selectedMinutes = pm;
                }
                rebuildDurationRow();
                ringView.triggerEcho(0.34f);
                updateDisplay(System.currentTimeMillis());
            }
        });
        btns.addView(resetBtn, new LinearLayout.LayoutParams(0, dp(48), 1f));
        btns.addView(new View(ctx), new LinearLayout.LayoutParams(dp(10), 1));
        btns.addView(startPauseBtn, new LinearLayout.LayoutParams(0, dp(48), 1.38f));
        btns.addView(new View(ctx), new LinearLayout.LayoutParams(dp(10), 1));
        btns.addView(auxBtn, new LinearLayout.LayoutParams(0, dp(48), 1f));
        controlsWrap.addView(btns, bLp);

        // 3. Focus Utility Row: Breath | Chime | Dim
        HorizontalScrollView optScroll = new HorizontalScrollView(ctx);
        optScroll.setHorizontalScrollBarEnabled(false);
        optScroll.setFillViewport(true);
        LinearLayout optRow = new LinearLayout(ctx);
        optRow.setOrientation(LinearLayout.HORIZONTAL);
        optRow.setGravity(Gravity.CENTER);

        breathBtn = makeGlassPill("Breath: Off", 0x18EFECE4, 0xFFCBC8BF, v -> {
            Haptics.tick(v);
            breathMode = (breathMode + 1) % 4;
            updateBreathBtn();
            ringView.triggerEcho(0.5f);
        });
        chimeBtn = makeGlassPill("Chime: On", 0x2CEFECE4, 0xFFEFECE4, v -> {
            Haptics.tick(v);
            chimeEnabled = !chimeEnabled;
            updateTogglePills();
            if (chimeEnabled) playCalmChime(528.0, 0.24f, 0.9f);
        });
        dimBtn = makeGlassPill("Dim: On", 0x2CEFECE4, 0xFFEFECE4, v -> {
            Haptics.tick(v);
            dimEnabled = !dimEnabled;
            updateTogglePills();
            vignetteView.animate().alpha(dimEnabled ? 1f : 0.24f).setDuration(360).start();
        });

        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(34));
        olp.leftMargin = dp(4);
        olp.rightMargin = dp(4);
        optRow.addView(breathBtn, olp);
        optRow.addView(chimeBtn, new LinearLayout.LayoutParams(olp));
        optRow.addView(dimBtn, new LinearLayout.LayoutParams(olp));
        optScroll.addView(optRow, new HorizontalScrollView.LayoutParams(
                HorizontalScrollView.LayoutParams.WRAP_CONTENT, HorizontalScrollView.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams optWrapLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        optWrapLp.bottomMargin = dp(10);
        controlsWrap.addView(optScroll, optWrapLp);

        // 4. Stopwatch Laps Card (cleanly GONE in Timer mode — zero wasted space)
        lapCard = new LinearLayout(ctx);
        lapCard.setOrientation(LinearLayout.VERTICAL);
        lapCard.setPadding(dp(14), dp(8), dp(14), dp(8));
        GradientDrawable lcBg = new GradientDrawable();
        lcBg.setColor(0x2E0E1015);
        lcBg.setCornerRadius(dp(16));
        lcBg.setStroke(dp(1), 0x18EFECE4);
        lapCard.setBackground(lcBg);
        lapCard.setVisibility(GONE);

        LinearLayout lapHead = new LinearLayout(ctx);
        lapHead.setOrientation(LinearLayout.HORIZONTAL);
        lapHead.setGravity(Gravity.CENTER_VERTICAL);
        lapHead.setPadding(dp(2), 0, dp(2), dp(5));

        TextView lapTitle = new TextView(ctx);
        lapTitle.setText("LAPS");
        lapTitle.setTextColor(0x88ACA9A0);
        lapTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        lapTitle.setLetterSpacing(0.16f);
        lapHead.addView(lapTitle, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        lapCountText = new TextView(ctx);
        lapCountText.setText("0");
        lapCountText.setTextColor(0x88ACA9A0);
        lapCountText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
        lapCountText.setFontFeatureSettings("tnum");
        lapHead.addView(lapCountText);
        lapCard.addView(lapHead);

        ScrollView lapScroll = new ScrollView(ctx);
        lapScroll.setVerticalScrollBarEnabled(false);
        lapList = new LinearLayout(ctx);
        lapList.setOrientation(LinearLayout.VERTICAL);
        lapScroll.addView(lapList);
        lapCard.addView(lapScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(76)));

        LinearLayout.LayoutParams lcLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lcLp.bottomMargin = dp(10);
        controlsWrap.addView(lapCard, lcLp);
        rebuildLaps();

        // 5. Hairline divider + centered Ambience row
        View div = new View(ctx);
        div.setBackgroundColor(0x18EFECE4);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(56), dp(1));
        dlp.topMargin = dp(2);
        dlp.bottomMargin = dp(8);
        controlsWrap.addView(div, dlp);

        TextView bgHdr = new TextView(ctx);
        bgHdr.setText("AMBIENCE");
        bgHdr.setTextColor(0x88ACA9A0);
        bgHdr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        bgHdr.setLetterSpacing(0.18f);
        bgHdr.setGravity(Gravity.CENTER);
        bgHdr.setTextAlignment(TEXT_ALIGNMENT_CENTER);
        bgHdr.setIncludeFontPadding(false);
        LinearLayout.LayoutParams bhLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        bhLp.bottomMargin = dp(7);
        controlsWrap.addView(bgHdr, bhLp);

        HorizontalScrollView bdScroll = new HorizontalScrollView(ctx);
        bdScroll.setHorizontalScrollBarEnabled(false);
        bdScroll.setFillViewport(true);
        backdropRow = new LinearLayout(ctx);
        backdropRow.setOrientation(LinearLayout.HORIZONTAL);
        backdropRow.setGravity(Gravity.CENTER);
        bdScroll.addView(backdropRow, new HorizontalScrollView.LayoutParams(
                HorizontalScrollView.LayoutParams.WRAP_CONTENT, HorizontalScrollView.LayoutParams.WRAP_CONTENT));
        rebuildBackdropRow();
        controlsWrap.addView(bdScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // ── Layer 2: Floating Quiet-mode hint (never shifts ring) ─────────────────
        quietHint = new TextView(ctx);
        quietHint.setText("tap anywhere to return");
        quietHint.setTextColor(0x7AEFECE4);
        quietHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        quietHint.setLetterSpacing(0.14f);
        quietHint.setTypeface(serif);
        quietHint.setGravity(Gravity.CENTER);
        quietHint.setTextAlignment(TEXT_ALIGNMENT_CENTER);
        quietHint.setIncludeFontPadding(false);
        quietHint.setAlpha(0f);
        quietHint.setVisibility(GONE);
        LayoutParams qhLp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        qhLp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        qhLp.bottomMargin = safeBotPx + dp(18);
        addView(quietHint, qhLp);

        updateBreathBtn();
        updateTogglePills();
        updateDisplay(System.currentTimeMillis());
    }

    /**
     * Applies window safe-area insets ONLY to foreground controls so the radial
     * vignette fills 100% edge-to-edge behind status bars and gesture bars.
     */
    public void setSafeInsets(int topPx, int botPx) {
        this.safeTopPx = Math.max(dp(14), topPx);
        this.safeBotPx = Math.max(dp(14), botPx);
        mainLayout.setPadding(dp(18), safeTopPx, dp(18), safeBotPx);
        LayoutParams qhLp = (LayoutParams) quietHint.getLayoutParams();
        qhLp.bottomMargin = safeBotPx + dp(18);
        quietHint.setLayoutParams(qhLp);
        if (focusHidden) {
            post(this::glideRingToScreenCenter);
        }
    }

    public void startLoop() {
        focusHidden = false;
        topBar.animate().cancel();
        controlsScroll.animate().cancel();
        clockBox.animate().cancel();
        quietHint.animate().cancel();

        topBar.setVisibility(VISIBLE);
        topBar.setAlpha(1f);
        topBar.setTranslationY(0f);
        controlsScroll.setVisibility(VISIBLE);
        controlsScroll.setAlpha(1f);
        controlsScroll.setTranslationY(0f);
        clockBox.setTranslationY(0f);
        quietHint.setVisibility(GONE);
        quietHint.setAlpha(0f);
        setPillColor(focusBtn, 0x1AEFECE4, 0xFFE5E2D9);
        focusBtn.setText("Quiet");

        lastTickMs = System.currentTimeMillis();
        handler.removeCallbacks(ticker);
        handler.post(ticker);
        cb.onBackdropSelected(activeBackdrop);

        setAlpha(0f);
        animate().alpha(1f).setDuration(260).setInterpolator(decel).start();
    }

    public void stop() {
        handler.removeCallbacks(ticker);
    }

    private void switchMode(boolean sw) {
        isStopwatch = sw;
        running = false;
        halfwayChimeDone = false;
        updateTabStyles();
        durScroll.setVisibility(sw ? GONE : VISIBLE);
        lapCard.setVisibility(sw ? VISIBLE : GONE);
        auxBtn.setText(sw ? "Lap" : "+1 min");
        updateStartBtn();
        ringView.triggerEcho(0.45f);
        updateDisplay(System.currentTimeMillis());
        if (focusHidden) {
            clockBox.post(this::glideRingToScreenCenter);
        }
    }

    private void updateTabStyles() {
        setSegTabStyle(tabTimer, !isStopwatch);
        setSegTabStyle(tabStopwatch, isStopwatch);
    }

    private void updateStartBtn() {
        String label = running ? "Pause" : ((!isStopwatch && timerRemainingMs <= 0L) ? "Again" : "Start");
        startPauseBtn.setText(label);
        GradientDrawable bg = (GradientDrawable) startPauseBtn.getBackground();
        if (running) {
            bg.setColor(0x2EEFECE4);
            bg.setStroke(dp(1), 0x52EFECE4);
            startPauseBtn.setTextColor(0xFFF5F2EB);
        } else {
            bg.setColor(0xFFE8E4DA);
            bg.setStroke(0, Color.TRANSPARENT);
            startPauseBtn.setTextColor(0xFF141518);
        }
    }

    private void updateBreathBtn() {
        String lbl = breathMode == 0 ? "Breath: Off"
                : (breathMode == 1 ? "Breath: 4-4-4-4"
                : (breathMode == 2 ? "Breath: 4-7-8" : "Breath: 5-5"));
        breathBtn.setText(lbl);
        setPillColor(breathBtn, breathMode > 0 ? 0x2CEFECE4 : 0x16EFECE4,
                breathMode > 0 ? 0xFFF3F0E8 : 0xFFC5C2B9);
    }

    private void updateTogglePills() {
        chimeBtn.setText(chimeEnabled ? "Chime: On" : "Chime: Off");
        setPillColor(chimeBtn, chimeEnabled ? 0x2CEFECE4 : 0x14EFECE4,
                chimeEnabled ? 0xFFF3F0E8 : 0xFF9C9A93);
        dimBtn.setText(dimEnabled ? "Dim: On" : "Dim: Off");
        setPillColor(dimBtn, dimEnabled ? 0x2CEFECE4 : 0x14EFECE4,
                dimEnabled ? 0xFFF3F0E8 : 0xFF9C9A93);
    }

    private void glideRingToScreenCenter() {
        int totalH = getHeight();
        if (totalH <= 0) return;
        float stageCenterInRoot = mainLayout.getTop() + ringStage.getTop() + ringStage.getHeight() * 0.5f;
        float dy = (totalH * 0.5f) - stageCenterInRoot;
        clockBox.animate().translationY(dy).setDuration(380).setInterpolator(decel).start();
    }

    private void setFocusHidden(boolean hide) {
        focusHidden = hide;
        if (hide) {
            focusBtn.setText("Show");
            setPillColor(focusBtn, 0x2CEFECE4, 0xFFF3F0E8);
            topBar.animate().alpha(0f).translationY(-dp(8)).setDuration(260).setInterpolator(decel)
                    .withEndAction(() -> { if (focusHidden) topBar.setVisibility(INVISIBLE); }).start();
            controlsScroll.animate().alpha(0f).translationY(dp(16)).setDuration(260).setInterpolator(decel)
                    .withEndAction(() -> { if (focusHidden) controlsScroll.setVisibility(INVISIBLE); }).start();
            glideRingToScreenCenter();
            quietHint.setVisibility(VISIBLE);
            quietHint.setAlpha(0f);
            quietHint.animate().alpha(1f).setStartDelay(180).setDuration(320).start();
            vignetteView.animate().alpha(dimEnabled ? 1f : 0.45f).setDuration(420).start();
        } else {
            focusBtn.setText("Quiet");
            setPillColor(focusBtn, 0x1AEFECE4, 0xFFE5E2D9);
            topBar.setVisibility(VISIBLE);
            topBar.animate().alpha(1f).translationY(0f).setDuration(260).setInterpolator(decel).start();
            controlsScroll.setVisibility(VISIBLE);
            controlsScroll.animate().alpha(1f).translationY(0f).setDuration(280).setInterpolator(decel).start();
            clockBox.animate().translationY(0f).setDuration(340).setInterpolator(decel).start();
            quietHint.animate().alpha(0f).setDuration(160)
                    .withEndAction(() -> { if (!focusHidden) quietHint.setVisibility(GONE); }).start();
            vignetteView.animate().alpha(dimEnabled ? 1f : 0.24f).setDuration(360).start();
        }
    }

    private void rebuildDurationRow() {
        presetDurRow.removeAllViews();
        for (int m : PRESET_MINUTES) {
            final int mm = m;
            boolean sel = (selectedMinutes == mm);
            TextView p = makeGlassPill(m + "m",
                    sel ? 0xFFE8E4DA : 0x18EFECE4,
                    sel ? 0xFF141518 : 0xFFDAD7CE,
                    v -> {
                        Haptics.tick(v);
                        selectedMinutes = mm;
                        timerDurationMs = mm * 60_000L;
                        timerRemainingMs = timerDurationMs;
                        running = false;
                        halfwayChimeDone = false;
                        rebuildDurationRow();
                        updateStartBtn();
                        ringView.triggerEcho(0.45f);
                        updateDisplay(System.currentTimeMillis());
                    });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, dp(34));
            lp.leftMargin = dp(3);
            lp.rightMargin = dp(3);
            presetDurRow.addView(p, lp);
        }
        boolean customSel = (selectedMinutes == -1);
        TextView customDur = makeGlassPill("Custom",
                customSel ? 0xFFE8E4DA : 0x1CEFECE4,
                customSel ? 0xFF141518 : 0xFFEAE7DF,
                v -> {
                    Haptics.soft(v);
                    promptCustomMinutes();
                });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(34));
        clp.leftMargin = dp(3);
        clp.rightMargin = dp(3);
        presetDurRow.addView(customDur, clp);
    }

    private void rebuildBackdropRow() {
        backdropRow.removeAllViews();
        for (int i = 0; i < BACKDROP_NAMES.length; i++) {
            final String nm = BACKDROP_NAMES[i];
            boolean sel = nm.equals(activeBackdrop);
            TextView p = makeGlassPill(BACKDROP_LABELS[i],
                    sel ? 0xFFE8E4DA : 0x16EFECE4,
                    sel ? 0xFF141518 : 0xFFD4D1C8,
                    v -> {
                        Haptics.tick(v);
                        activeBackdrop = nm;
                        cb.onBackdropSelected(nm);
                        ringView.triggerEcho(0.5f);
                        rebuildBackdropRow();
                    });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, dp(32));
            lp.leftMargin = dp(3);
            lp.rightMargin = dp(3);
            backdropRow.addView(p, lp);
        }
    }

    private void rebuildLaps() {
        lapCountText.setText(String.valueOf(laps.size()));
        lapList.removeAllViews();
        if (laps.isEmpty()) {
            TextView empty = new TextView(ctx);
            empty.setText("Tap Lap while running");
            empty.setTextColor(0x709C9A93);
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            empty.setGravity(Gravity.CENTER);
            empty.setTextAlignment(TEXT_ALIGNMENT_CENTER);
            empty.setPadding(dp(8), dp(22), dp(8), dp(12));
            lapList.addView(empty, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            return;
        }
        for (int i = 0; i < laps.size(); i++) {
            String[] pair = laps.get(i);
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(2), dp(5), dp(2), dp(5));

            TextView tagTv = new TextView(ctx);
            tagTv.setText(pair[0]);
            tagTv.setTextColor(i == 0 ? 0xFFD9D5CC : 0xFF9C9A93);
            tagTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            row.addView(tagTv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            TextView timeTv = new TextView(ctx);
            timeTv.setText(pair[1]);
            timeTv.setTextColor(i == 0 ? 0xFFF3F0E8 : 0xFFC5C2B9);
            timeTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            timeTv.setFontFeatureSettings("tnum");
            timeTv.setGravity(Gravity.END);
            row.addView(timeTv);

            lapList.addView(row, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

            if (i < laps.size() - 1) {
                View sep = new View(ctx);
                sep.setBackgroundColor(0x10EFECE4);
                lapList.addView(sep, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, 1));
            }
        }
    }

    private void promptCustomMinutes() {
        EditText in = new EditText(ctx);
        in.setInputType(InputType.TYPE_CLASS_NUMBER);
        in.setHint("Minutes (1–240)");
        in.setTextColor(0xFFEFECE4);
        in.setHintTextColor(0xFF8E8C85);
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
                            selectedMinutes = -1;
                            for (int pm : PRESET_MINUTES) if (pm == m) selectedMinutes = m;
                            timerDurationMs = m * 60_000L;
                            timerRemainingMs = timerDurationMs;
                            running = false;
                            halfwayChimeDone = false;
                            rebuildDurationRow();
                            updateStartBtn();
                            ringView.triggerEcho(0.4f);
                            updateDisplay(System.currentTimeMillis());
                        }
                    } catch (Exception ignored) {}
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void updateDisplay(long now) {
        float density = ctx.getResources().getDisplayMetrics().density;
        float ringDp = ringSizePx / Math.max(1f, density);
        if (isStopwatch) {
            timeText.setText(formatMs(swElapsedMs, true));
            float baseSp = swElapsedMs >= 3600_000L ? 32f : 38f;
            timeText.setTextSize(TypedValue.COMPLEX_UNIT_SP, Math.min(baseSp, ringDp * 0.145f));
            ringView.progress = (swElapsedMs % 60_000L) / 60_000f;
        } else {
            timeText.setText(formatMs(timerRemainingMs, false));
            float baseSp = timerRemainingMs >= 3600_000L ? 34f : 48f;
            timeText.setTextSize(TypedValue.COMPLEX_UNIT_SP, Math.min(baseSp, ringDp * 0.175f));
            ringView.progress = timerDurationMs > 0
                    ? Math.max(0f, Math.min(1f, timerRemainingMs / (float) timerDurationMs))
                    : 0f;
        }

        // Smooth organic breathing guide animation + calm halo
        float halo = 0.24f;
        if (breathMode == 1) { // Box 4-4-4-4
            float p = (now % 16000L) / 1000f;
            float e;
            if (p < 4f) { e = easeInOut(p / 4f); breathLabel.setText("inhale"); }
            else if (p < 8f) { e = 1f; breathLabel.setText("hold"); }
            else if (p < 12f) { e = 1f - easeInOut((p - 8f) / 4f); breathLabel.setText("exhale"); }
            else { e = 0f; breathLabel.setText("rest"); }
            ringView.breathScale = 0.90f + 0.10f * e;
            halo = 0.30f + 0.65f * e;
        } else if (breathMode == 2) { // Calm 4-7-8
            float p = (now % 19000L) / 1000f;
            float e;
            if (p < 4f) { e = easeInOut(p / 4f); breathLabel.setText("inhale"); }
            else if (p < 11f) { e = 1f; breathLabel.setText("hold gently"); }
            else { e = 1f - easeInOut((p - 11f) / 8f); breathLabel.setText("exhale slowly"); }
            ringView.breathScale = 0.90f + 0.10f * e;
            halo = 0.30f + 0.65f * e;
        } else if (breathMode == 3) { // Coherent 5-5
            float p = (now % 10000L) / 1000f;
            float e = p < 5f ? easeInOut(p / 5f) : (1f - easeInOut((p - 5f) / 5f));
            breathLabel.setText(p < 5f ? "inhale" : "exhale");
            ringView.breathScale = 0.91f + 0.09f * e;
            halo = 0.28f + 0.62f * e;
        } else {
            if (running) {
                float p = (now % 5400L) / 5400f;
                float wave = 0.5f - 0.5f * (float) Math.cos(p * Math.PI * 2.0);
                ringView.breathScale = 0.985f + 0.015f * wave;
                halo = 0.32f + 0.38f * wave;
                breathLabel.setText(isStopwatch ? "counting" : "focusing");
            } else {
                float p = (now % 7600L) / 7600f;
                float wave = 0.5f - 0.5f * (float) Math.cos(p * Math.PI * 2.0);
                ringView.breathScale = 0.994f + 0.006f * wave;
                halo = 0.18f + 0.14f * wave;
                breathLabel.setText(isStopwatch ? "stopwatch" : (timerRemainingMs == 0L ? "complete" : "ready"));
            }
        }
        ringView.haloStrength = halo;
        ringView.running = running;
        ringView.stepEchoes(now);
        ringView.invalidate();
    }

    private static float easeInOut(float t) {
        float c = Math.max(0f, Math.min(1f, t));
        return c * c * (3f - 2f * c);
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

    private void playCalmChime(double baseFreq, float gain, float seconds) {
        new Thread(() -> {
            try {
                int sr = 22050;
                int dur = Math.round(sr * seconds);
                short[] pcm = new short[dur];
                for (int i = 0; i < dur; i++) {
                    double t = i / (double) sr;
                    double env = Math.exp(-t * (2.6 / Math.max(0.8f, seconds))) * Math.min(1.0, t * 48.0);
                    double sig = Math.sin(2.0 * Math.PI * baseFreq * t) * 0.58
                            + Math.sin(2.0 * Math.PI * (baseFreq * 1.5) * t) * 0.18
                            + Math.sin(2.0 * Math.PI * (baseFreq * 2.0) * t) * 0.24;
                    pcm[i] = (short) (sig * env * 14500.0 * gain);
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
                Thread.sleep((long) (seconds * 1000f) + 120L);
                track.release();
            } catch (Throwable ignored) {}
        }, "FluidiaChime").start();
    }

    /**
     * Minimalist watch-face dial ring with cached unit RadialGradient (zero per-frame GC),
     * safe outer headroom so the halo and ripple echoes never clip to a square.
     */
    private static class RingView extends View {
        float progress = 1f;
        float breathScale = 1f;
        float haloStrength = 0.24f;
        boolean running = false;

        private static class Echo {
            final long startMs;
            final float alpha;
            Echo(long startMs, float alpha) { this.startMs = startMs; this.alpha = alpha; }
        }
        private final List<Echo> echoes = new ArrayList<>();

        final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint innerRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint tickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint arcGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint beadPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint echoPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RadialGradient haloShader;
        final Matrix haloMatrix = new Matrix();
        final RectF rect = new RectF();
        final float d;

        RingView(Context ctx) {
            super(ctx);
            d = ctx.getResources().getDisplayMetrics().density;

            haloShader = new RadialGradient(
                    0f, 0f, 1f,
                    new int[]{0xFFEEEBE3, 0x55EEEBE3, 0x00EEEBE3},
                    new float[]{0.0f, 0.56f, 1.0f},
                    Shader.TileMode.CLAMP);
            haloPaint.setShader(haloShader);

            fillPaint.setStyle(Paint.Style.FILL);
            fillPaint.setColor(0x200A0C12);

            innerRingPaint.setStyle(Paint.Style.STROKE);
            innerRingPaint.setColor(0x14EFECE4);
            innerRingPaint.setStrokeWidth(0.9f * d);

            tickPaint.setStyle(Paint.Style.STROKE);
            tickPaint.setStrokeCap(Paint.Cap.ROUND);

            trackPaint.setStyle(Paint.Style.STROKE);
            trackPaint.setColor(0x24EFECE4);
            trackPaint.setStrokeWidth(1.6f * d);

            arcGlowPaint.setStyle(Paint.Style.STROKE);
            arcGlowPaint.setStrokeCap(Paint.Cap.ROUND);
            arcGlowPaint.setColor(0x2EEFECE4);
            arcGlowPaint.setStrokeWidth(8.0f * d);

            arcPaint.setStyle(Paint.Style.STROKE);
            arcPaint.setStrokeCap(Paint.Cap.ROUND);
            arcPaint.setColor(0xEEE8E4DA);
            arcPaint.setStrokeWidth(2.6f * d);

            beadPaint.setStyle(Paint.Style.FILL);
            beadPaint.setColor(0xFFF6F3EC);

            echoPaint.setStyle(Paint.Style.STROKE);
            echoPaint.setStrokeWidth(1.2f * d);
        }

        void triggerEcho(float strength) {
            echoes.add(new Echo(System.currentTimeMillis(), Math.max(0.15f, Math.min(1f, strength))));
            if (echoes.size() > 5) echoes.remove(0);
        }

        void stepEchoes(long now) {
            for (int i = echoes.size() - 1; i >= 0; i--) {
                if (now - echoes.get(i).startMs > 1650L) echoes.remove(i);
            }
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            if (w <= 0f || h <= 0f) return;
            float cx = w * 0.5f, cy = h * 0.5f;
            // 0.365 leaves generous headroom so halo (1.30x) and echoes (1.28x) NEVER hit box edge
            float baseR = Math.min(w, h) * 0.365f;
            float r = baseR * breathScale;
            long now = System.currentTimeMillis();

            // 1. Soft breathing radial halo (cached shader scaled via matrix)
            float haloR = r * 1.32f;
            haloMatrix.reset();
            haloMatrix.setScale(haloR, haloR);
            haloMatrix.postTranslate(cx, cy);
            haloShader.setLocalMatrix(haloMatrix);
            haloPaint.setAlpha(Math.round((0.08f + 0.16f * haloStrength) * 255f));
            c.drawCircle(cx, cy, haloR, haloPaint);

            // 2. Expanding calm echo ripples
            for (Echo ec : echoes) {
                float t = (now - ec.startMs) / 1650f;
                if (t < 0f || t > 1f) continue;
                float ease = 1f - (1f - t) * (1f - t);
                float er = r + baseR * 0.30f * ease;
                int ea = Math.round(ec.alpha * (1f - ease) * 145f);
                echoPaint.setColor(Color.argb(ea, 239, 236, 228));
                c.drawCircle(cx, cy, er, echoPaint);
            }

            // 3. Quiet tinted center disc + delicate inner rim
            c.drawCircle(cx, cy, r - 4f * d, fillPaint);
            c.drawCircle(cx, cy, r - 14f * d, innerRingPaint);

            // 4. 60 delicate hairline watch-face dial ticks
            float outerTick = r - 6f * d;
            for (int i = 0; i < 60; i++) {
                boolean major = (i % 5 == 0);
                double a = (i * 6.0 - 90.0) * Math.PI / 180.0;
                float ca = (float) Math.cos(a), sa = (float) Math.sin(a);
                float innerTick = outerTick - (major ? 6.0f : 3.0f) * d;
                tickPaint.setStrokeWidth((major ? 1.2f : 0.75f) * d);
                tickPaint.setColor(major ? 0x4CEFECE4 : 0x20EFECE4);
                c.drawLine(cx + ca * innerTick, cy + sa * innerTick,
                        cx + ca * outerTick, cy + sa * outerTick, tickPaint);
            }

            // 5. Base hairline track
            rect.set(cx - r, cy - r, cx + r, cy + r);
            c.drawArc(rect, 0f, 360f, false, trackPaint);

            // 6. Glowing progress arc + luminous alabaster tip bead
            float sweep = Math.max(0f, Math.min(360f, progress * 360f));
            if (sweep > 0.5f) {
                arcGlowPaint.setColor(Color.argb(Math.round((0.14f + 0.14f * haloStrength) * 255f), 239, 236, 228));
                c.drawArc(rect, -90f, sweep, false, arcGlowPaint);
                c.drawArc(rect, -90f, sweep, false, arcPaint);

                if (sweep < 358f) {
                    double tipRad = (-90.0 + sweep) * Math.PI / 180.0;
                    float bx = cx + (float) Math.cos(tipRad) * r;
                    float by = cy + (float) Math.sin(tipRad) * r;
                    beadPaint.setColor(0x52EFECE4);
                    c.drawCircle(bx, by, (running ? 6.2f : 4.8f) * d, beadPaint);
                    beadPaint.setColor(0xFFF6F3EC);
                    c.drawCircle(bx, by, (running ? 3.2f : 2.6f) * d, beadPaint);
                }
            }
        }
    }

    private TextView makeCircleBtn(String txt, OnClickListener l) {
        TextView tv = new TextView(ctx);
        tv.setText(txt);
        tv.setTextColor(0xFFEAE7DF);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f);
        tv.setGravity(Gravity.CENTER);
        tv.setTextAlignment(TEXT_ALIGNMENT_CENTER);
        tv.setIncludeFontPadding(false);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(0x280E1015);
        bg.setStroke(dp(1), 0x22EFECE4);
        tv.setBackground(bg);
        tv.setOnClickListener(l);
        return tv;
    }

    private TextView makeSegTab(String txt, boolean active, OnClickListener l) {
        TextView tv = new TextView(ctx);
        tv.setText(txt);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        tv.getPaint().setFakeBoldText(true);
        tv.setGravity(Gravity.CENTER);
        tv.setTextAlignment(TEXT_ALIGNMENT_CENTER);
        tv.setIncludeFontPadding(false);
        tv.setPadding(dp(15), dp(7), dp(15), dp(7));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(17));
        tv.setBackground(bg);
        setSegTabStyle(tv, active);
        tv.setOnClickListener(l);
        return tv;
    }

    private void setSegTabStyle(TextView tv, boolean active) {
        tv.setTextColor(active ? 0xFF141518 : 0xFFC5C2B9);
        GradientDrawable bg = (GradientDrawable) tv.getBackground();
        bg.setColor(active ? 0xFFE8E4DA : 0x00000000);
    }

    private TextView makeGlassPill(String txt, int bgCol, int fgCol, OnClickListener l) {
        TextView tv = new TextView(ctx);
        tv.setText(txt);
        tv.setTextColor(fgCol);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
        tv.getPaint().setFakeBoldText(true);
        tv.setGravity(Gravity.CENTER);
        tv.setTextAlignment(TEXT_ALIGNMENT_CENTER);
        tv.setIncludeFontPadding(false);
        tv.setPadding(dp(13), dp(6), dp(13), dp(6));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(bgCol);
        bg.setCornerRadius(dp(17));
        bg.setStroke(dp(1), 0x1EEFECE4);
        tv.setBackground(bg);
        if (l != null) tv.setOnClickListener(l);
        return tv;
    }

    private void setPillColor(TextView tv, int bgCol, int fgCol) {
        tv.setTextColor(fgCol);
        GradientDrawable bg = (GradientDrawable) tv.getBackground();
        bg.setColor(bgCol);
    }

    private TextView makeActionBtn(String txt, int bgCol, int fgCol, boolean bordered, OnClickListener l) {
        TextView tv = new TextView(ctx);
        tv.setText(txt);
        tv.setTextColor(fgCol);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.8f);
        tv.getPaint().setFakeBoldText(true);
        tv.setGravity(Gravity.CENTER);
        tv.setTextAlignment(TEXT_ALIGNMENT_CENTER);
        tv.setIncludeFontPadding(false);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(bgCol);
        bg.setCornerRadius(dp(24));
        if (bordered) bg.setStroke(dp(1), 0x22EFECE4);
        tv.setBackground(bg);
        tv.setOnClickListener(l);
        return tv;
    }

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, ctx.getResources().getDisplayMetrics()));
    }
}
