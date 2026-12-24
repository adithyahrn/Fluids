package com.fluidmotion.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.WallpaperManager;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.net.Uri;
import android.opengl.GLSurfaceView;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.SparseArray;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity implements SensorEventListener, ControlPanelView.Callbacks {
    private static final int REQ_AUDIO = 101;
    private static final int REQ_STORAGE = 102;

    private static final int SCREEN_HOME = 0;
    private static final int SCREEN_STUDIO = 1;
    private static final int SCREEN_TIMER = 2;

    private GLSurfaceView glView;
    private FluidRenderer renderer;
    private FluidConfig config;
    private final List<FieldObject> fields = new ArrayList<>();
    private int nextFieldId = 1;
    private int selectedFieldId = -1;

    private HomeMenuView homeMenu;
    private TimerOverlayView timerOverlay;
    private ControlPanelView controlPanel;
    private View panelScrim;
    private LinearLayout topBar;
    private LinearLayout bottomBar;
    private LinearLayout objectInspector;
    private LinearLayout modeStrip;
    private TextView fpsBadge;
    private TextView modeTitle;
    private TextView zenRestoreDot;
    private TextView objLabel;

    private int currentScreen = SCREEN_HOME;
    private boolean panelOpen = false;
    private boolean zenMode = false;
    private int lastBottomInsetPx = 0;

    private SensorManager sensorManager;
    private Sensor accelerometer;
    private long lastShakeMs = 0L;
    private float smoothAx = 0f, smoothAy = 0f;

    private AudioReactor audioReactor;
    private Bitmap pendingScreenshot = null;

    private static class PointerState {
        float x, y;
        float startX, startY;
        float colorSeed;
        int dragFieldId = -1;
        long downTimeMs;
        boolean moved;
    }
    private final SparseArray<PointerState> pointers = new SparseArray<>();
    private long lastTapMs = 0L;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        config = PresetStore.loadActiveConfig(this);
        Haptics.init(this);
        Haptics.enabled = config.hapticsEnabled;
        fields.addAll(PresetStore.loadActiveFields(this));
        for (FieldObject f : fields) {
            if (f.id >= nextFieldId) nextFieldId = f.id + 1;
        }

        sensorManager = (SensorManager) getSystemService(SENSOR_SERVICE);
        if (sensorManager != null) {
            accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        }

        audioReactor = new AudioReactor((bass, mid, treble, energy, beat) -> {
            if (renderer != null) renderer.setAudioLevels(bass, mid, treble, energy, beat);
        });

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        // OpenGL ES 3.0 Surface
        glView = new GLSurfaceView(this);
        glView.setEGLContextClientVersion(3);
        glView.setPreserveEGLContextOnPause(true);
        renderer = new FluidRenderer(config);
        renderer.setFields(fields);
        renderer.setFpsListener(fps -> runOnUiThread(() -> {
            if (fpsBadge != null) {
                fpsBadge.setText(fps + " fps");
            }
        }));
        glView.setRenderer(renderer);
        glView.setRenderMode(GLSurfaceView.RENDERMODE_CONTINUOUSLY);
        glView.setOnTouchListener(this::handleCanvasTouch);
        root.addView(glView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // Studio Top Bar
        topBar = buildTopBar();
        FrameLayout.LayoutParams tbLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        tbLp.gravity = Gravity.TOP;
        tbLp.setMargins(dp(12), dp(34), dp(12), 0);
        root.addView(topBar, tbLp);

        // Studio Floating Object Inspector (visible when a FieldObject is selected)
        objectInspector = buildObjectInspector();
        objectInspector.setVisibility(View.GONE);
        FrameLayout.LayoutParams oiLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        oiLp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        oiLp.setMargins(dp(12), 0, dp(12), dp(76));
        root.addView(objectInspector, oiLp);

        // Studio Bottom Quick Mode Bar
        bottomBar = buildBottomBar();
        FrameLayout.LayoutParams bbLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        bbLp.gravity = Gravity.BOTTOM;
        bbLp.setMargins(dp(12), 0, dp(12), dp(18));
        root.addView(bottomBar, bbLp);

        // Subtle tap-outside scrim behind the Tune sheet so tapping above it closes immediately
        panelScrim = new View(this);
        panelScrim.setBackgroundColor(0x52000000);
        panelScrim.setVisibility(View.GONE);
        panelScrim.setAlpha(0f);
        panelScrim.setOnClickListener(v -> { Haptics.soft(v); togglePanel(false); });
        root.addView(panelScrim, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // Collapsible 7-tab Control Panel
        controlPanel = new ControlPanelView(this, config, fields, this);
        controlPanel.setScrimView(panelScrim);
        controlPanel.setVisibility(View.GONE);
        int panelH = Math.round(getResources().getDisplayMetrics().heightPixels * 0.54f);
        FrameLayout.LayoutParams cpLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, Math.max(dp(350), panelH));
        cpLp.gravity = Gravity.BOTTOM;
        root.addView(controlPanel, cpLp);

        // Zen restore dot
        zenRestoreDot = new TextView(this);
        zenRestoreDot.setText("UI");
        zenRestoreDot.setTextColor(0xDDEFECE4);
        zenRestoreDot.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        zenRestoreDot.getPaint().setFakeBoldText(true);
        zenRestoreDot.setGravity(Gravity.CENTER);
        GradientDrawable zdBg = new GradientDrawable();
        zdBg.setColor(0x720E1015);
        zdBg.setShape(GradientDrawable.OVAL);
        zdBg.setStroke(dp(1), 0x40EFECE4);
        zenRestoreDot.setBackground(zdBg);
        zenRestoreDot.setVisibility(View.GONE);
        zenRestoreDot.setOnClickListener(v -> { Haptics.soft(v); setZenMode(false); });
        FrameLayout.LayoutParams zdLp = new FrameLayout.LayoutParams(dp(36), dp(36));
        zdLp.gravity = Gravity.TOP | Gravity.END;
        zdLp.setMargins(0, dp(34), dp(14), 0);
        root.addView(zenRestoreDot, zdLp);

        // Timer & Stopwatch Overlay
        timerOverlay = new TimerOverlayView(this, new TimerOverlayView.Callbacks() {
            @Override public void onExitToHome() { showScreen(SCREEN_HOME); }
            @Override public void onBackdropSelected(String presetName) { applyAmbientPreset(presetName, true); }
            @Override public void onTimerPulse() { renderer.triggerBurst(2); }
        });
        timerOverlay.setVisibility(View.GONE);
        root.addView(timerOverlay, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // Home Screen Menu Overlay
        homeMenu = new HomeMenuView(this, new HomeMenuView.Callbacks() {
            @Override public void onOpenFluidStudio() {
                config.simMode = FluidConfig.SIM_HYBRID;
                config.autoMotion = false;
                onConfigChanged();
                showScreen(SCREEN_STUDIO);
                renderer.clearFluid();
            }
            @Override public void onOpenParticleLab() {
                config.simMode = FluidConfig.SIM_PARTICLES_ONLY;
                config.particlesEnabled = true;
                config.autoMotion = false;
                if (config.particleOpacity < 0.45f) config.particleOpacity = 0.72f;
                if (config.particleBrightness < 0.45f) config.particleBrightness = 0.74f;
                if (config.particleCount < 1000) config.particleCount = 2400;
                if (config.particleSize < 2.4f) config.particleSize = 3.6f;
                onConfigChanged();
                showScreen(SCREEN_STUDIO);
                renderer.triggerBurst(1);
            }
            @Override public void onOpenTimerMode() {
                showScreen(SCREEN_TIMER);
            }
            @Override public void onOpenFunPresets() {
                showScreen(SCREEN_STUDIO);
                controlPanel.setActiveTab(ControlPanelView.TAB_PRESETS);
                togglePanel(true);
            }
            @Override public void onOpenLiveWallpaper() {
                onLaunchLiveWallpaper();
            }
            @Override public void onOpenQuickSettings() {
                showScreen(SCREEN_STUDIO);
                controlPanel.setActiveTab(ControlPanelView.TAB_OPACITY);
                togglePanel(true);
            }
            @Override public void onWaterTouch(float nx, float ny, float dx, float dy, boolean isDown) {
                float[] rgb = renderer.pickFluidColor((float) ((nx + ny) * 0.5), 0.35f);
                float dMul = isDown ? 0.24f : 0.16f;
                renderer.queueSplat(nx, ny, dx * 650f, dy * 650f,
                        rgb[0] * dMul, rgb[1] * dMul, rgb[2] * dMul,
                        0.009f, 0, 0f, false, false);
                renderer.setParticleTouch(0, nx, ny, dx, dy, ParticleEngine.TOUCH_SWIRL, 4.2f);
                renderer.queueParticleSpawn(nx, ny, dx, dy, isDown ? 8 : 2, isDown ? 0.032f : 0.018f, isDown ? 0.22f : 0.12f);
            }
        });
        root.addView(homeMenu, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // Apply real safe-area insets for notches, camera cutouts, and gesture bars
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            int top = dp(24);
            int bot = dp(16);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                android.graphics.Insets sys = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                top = Math.max(dp(14), sys.top + dp(6));
                bot = Math.max(dp(12), sys.bottom + dp(8));
            } else {
                top = Math.max(dp(18), insets.getSystemWindowInsetTop() + dp(6));
                bot = Math.max(dp(12), insets.getSystemWindowInsetBottom() + dp(8));
            }
            FrameLayout.LayoutParams tLp = (FrameLayout.LayoutParams) topBar.getLayoutParams();
            tLp.setMargins(dp(12), top, dp(12), 0);
            topBar.setLayoutParams(tLp);

            FrameLayout.LayoutParams bLp = (FrameLayout.LayoutParams) bottomBar.getLayoutParams();
            bLp.setMargins(dp(12), 0, dp(12), bot);
            bottomBar.setLayoutParams(bLp);

            FrameLayout.LayoutParams oLp = (FrameLayout.LayoutParams) objectInspector.getLayoutParams();
            oLp.setMargins(dp(12), 0, dp(12), bot + dp(60));
            objectInspector.setLayoutParams(oLp);

            FrameLayout.LayoutParams zLp = (FrameLayout.LayoutParams) zenRestoreDot.getLayoutParams();
            zLp.setMargins(0, top, dp(14), 0);
            zenRestoreDot.setLayoutParams(zLp);

            lastBottomInsetPx = bot;
            controlPanel.setBottomInset(bot);
            homeMenu.setSafeInsets(top, bot);
            timerOverlay.setPadding(0, top, 0, bot);
            return insets;
        });

        // Register modern predictive back gesture handler on Android 13+ (API 33+)
        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                    this::handleBackAction);
        }

        setContentView(root);
        applyImmersive();
        showScreen(SCREEN_HOME);
    }

    private void showScreen(int screen) {
        currentScreen = screen;
        panelOpen = false;
        zenMode = false;
        controlPanel.animate().cancel();
        controlPanel.setTranslationY(0f);
        controlPanel.setVisibility(View.GONE);
        if (panelScrim != null) {
            panelScrim.animate().cancel();
            panelScrim.setAlpha(0f);
            panelScrim.setVisibility(View.GONE);
        }
        zenRestoreDot.setVisibility(View.GONE);
        objectInspector.setVisibility(View.GONE);
        selectedFieldId = -1;
        renderer.setSelectedFieldId(-1);
        renderer.clearParticleTouch();

        if (screen == SCREEN_HOME) {
            homeMenu.setVisibility(View.VISIBLE);
            homeMenu.start();
            timerOverlay.setVisibility(View.GONE);
            timerOverlay.stop();
            topBar.setVisibility(View.GONE);
            bottomBar.setVisibility(View.GONE);
            applyAmbientPreset("Midnight Zen", true);
        } else if (screen == SCREEN_TIMER) {
            homeMenu.stop();
            homeMenu.setVisibility(View.GONE);
            topBar.setVisibility(View.GONE);
            bottomBar.setVisibility(View.GONE);
            timerOverlay.setVisibility(View.VISIBLE);
            timerOverlay.startLoop();
        } else {
            homeMenu.stop();
            homeMenu.setVisibility(View.GONE);
            timerOverlay.setVisibility(View.GONE);
            timerOverlay.stop();
            renderer.setAmbientOverride(null);
            renderer.setConfig(config);
            topBar.setVisibility(View.VISIBLE);
            bottomBar.setVisibility(View.VISIBLE);
            updateModeTitle();
            rebuildModeStrip();
        }
        applyImmersive();
    }

    private void applyAmbientPreset(String name, boolean gentleDim) {
        for (PresetStore.Preset p : PresetStore.getBuiltInPresets()) {
            if (p.name.equalsIgnoreCase(name)) {
                FluidConfig amb = p.config.copy();
                amb.autoMotion = true;
                amb.autoMotionIntensity = Math.min(0.42f, amb.autoMotionIntensity + 0.15f);
                amb.autoMotionSpeed = 0.45f;
                if (gentleDim) {
                    amb.brightness = Math.min(amb.brightness, 0.40f);
                    amb.particleBrightness = Math.min(amb.particleBrightness, 0.50f);
                    amb.bloomIntensity = Math.min(amb.bloomIntensity, 0.16f);
                }
                amb.paused = false;
                renderer.setAmbientOverride(amb);
                return;
            }
        }
    }

    private void updateModeTitle() {
        if (modeTitle == null) return;
        if (config.simMode == FluidConfig.SIM_PARTICLES_ONLY) modeTitle.setText("Particles");
        else if (config.simMode == FluidConfig.SIM_FLUID_ONLY) modeTitle.setText("Fluid");
        else modeTitle.setText("Fluidia");
    }

    private LinearLayout buildTopBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(8), dp(6), dp(8), dp(6));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x880E1015);
        bg.setCornerRadius(dp(22));
        bg.setStroke(dp(1), 0x22EFECE4);
        bar.setBackground(bg);

        bar.addView(makeTopPill("‹", v -> { Haptics.soft(v); showScreen(SCREEN_HOME); }));

        LinearLayout brand = new LinearLayout(this);
        brand.setOrientation(LinearLayout.VERTICAL);
        brand.setPadding(dp(8), 0, 0, 0);
        modeTitle = new TextView(this);
        modeTitle.setText("Fluidia");
        modeTitle.setTypeface(android.graphics.Typeface.create(android.graphics.Typeface.SERIF, android.graphics.Typeface.NORMAL));
        modeTitle.setTextColor(0xFFF3F0E8);
        modeTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        fpsBadge = new TextView(this);
        fpsBadge.setText("60 fps");
        fpsBadge.setTextColor(0xFFACA9A0);
        fpsBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        brand.addView(modeTitle);
        brand.addView(fpsBadge);
        bar.addView(brand, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        HorizontalScrollView actScroll = new HorizontalScrollView(this);
        actScroll.setHorizontalScrollBarEnabled(false);
        actScroll.setFillViewport(true);
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        actions.addView(makeTopPill("Text", v -> { Haptics.soft(v); onStampTextRequested(); }));
        actions.addView(makeTopPill("Burst", v -> { Haptics.firm(v); onTriggerFirework(); }));
        actions.addView(makeTopPill("Save", v -> { Haptics.soft(v); takeScreenshot(); }));
        actions.addView(makeTopPill("Timer", v -> { Haptics.soft(v); showScreen(SCREEN_TIMER); }));
        actions.addView(makeTopPill("Hide", v -> { Haptics.soft(v); setZenMode(true); }));
        actScroll.addView(actions);
        LinearLayout.LayoutParams asLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        asLp.leftMargin = dp(8);
        bar.addView(actScroll, asLp);
        return bar;
    }

    private TextView makeTopPill(String label, View.OnClickListener l) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(0xFFE5E2D9);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tv.setPadding(dp(9), dp(6), dp(9), dp(6));
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(0x1AEFECE4);
        gd.setCornerRadius(dp(14));
        tv.setBackground(gd);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(4);
        tv.setLayoutParams(lp);
        tv.setOnClickListener(l);
        return tv;
    }

    private LinearLayout buildObjectInspector() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(10), dp(6), dp(10), dp(6));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xCC0E1015);
        bg.setCornerRadius(dp(18));
        bg.setStroke(dp(1), 0x38EFECE4);
        bar.setBackground(bg);

        objLabel = new TextView(this);
        objLabel.setText("Object");
        objLabel.setTextColor(0xFFE8E4DA);
        objLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        objLabel.setPadding(0, 0, dp(6), 0);
        bar.addView(objLabel);

        bar.addView(makeTopPill("Rot", v -> {
            Haptics.tick(v);
            FieldObject f = findFieldById(selectedFieldId);
            if (f != null) { f.angle += 0.5236f; renderer.setFields(fields); PresetStore.saveActiveState(this, config, fields); }
        }));
        bar.addView(makeTopPill("−Str", v -> {
            Haptics.tick(v);
            FieldObject f = findFieldById(selectedFieldId);
            if (f != null) { f.strength = Math.max(0.3f, f.strength - 0.5f); renderer.setFields(fields); PresetStore.saveActiveState(this, config, fields); }
        }));
        bar.addView(makeTopPill("+Str", v -> {
            Haptics.tick(v);
            FieldObject f = findFieldById(selectedFieldId);
            if (f != null) { f.strength = Math.min(5.0f, f.strength + 0.5f); renderer.setFields(fields); PresetStore.saveActiveState(this, config, fields); }
        }));
        bar.addView(makeTopPill("Clr", v -> {
            Haptics.soft(v);
            FieldObject f = findFieldById(selectedFieldId);
            if (f != null) {
                ColorPickerDialog.show(this, "Object Color", f.color, c -> {
                    f.color = c; renderer.setFields(fields); PresetStore.saveActiveState(this, config, fields);
                });
            }
        }));
        bar.addView(makeTopPill("Del", v -> {
            Haptics.firm(v);
            removeFieldById(selectedFieldId);
            selectField(-1);
            renderer.setFields(fields);
            PresetStore.saveActiveState(this, config, fields);
        }));
        return bar;
    }

    private void selectField(int id) {
        selectedFieldId = id;
        renderer.setSelectedFieldId(id);
        FieldObject f = findFieldById(id);
        if (f != null && currentScreen == SCREEN_STUDIO && !panelOpen && !zenMode) {
            objLabel.setText(FieldObject.TYPE_SHORT[Math.min(f.type, FieldObject.TYPE_SHORT.length - 1)]);
            objectInspector.setVisibility(View.VISIBLE);
        } else {
            objectInspector.setVisibility(View.GONE);
        }
    }

    private LinearLayout buildBottomBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(8), dp(6), dp(8), dp(6));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x900E1015);
        bg.setCornerRadius(dp(26));
        bg.setStroke(dp(1), 0x22EFECE4);
        bar.setBackground(bg);

        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        modeStrip = new LinearLayout(this);
        modeStrip.setOrientation(LinearLayout.HORIZONTAL);
        scroll.addView(modeStrip);
        rebuildModeStrip();
        bar.addView(scroll, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView ctrlBtn = new TextView(this);
        ctrlBtn.setText("Tune");
        ctrlBtn.setTextColor(0xFF141518);
        ctrlBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        ctrlBtn.getPaint().setFakeBoldText(true);
        ctrlBtn.setPadding(dp(16), dp(9), dp(16), dp(9));
        GradientDrawable cbBg = new GradientDrawable();
        cbBg.setColor(0xFFE8E4DA);
        cbBg.setCornerRadius(dp(18));
        ctrlBtn.setBackground(cbBg);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.leftMargin = dp(8);
        ctrlBtn.setOnClickListener(v -> { Haptics.soft(v); togglePanel(true); });
        bar.addView(ctrlBtn, clp);
        return bar;
    }

    private void rebuildModeStrip() {
        if (modeStrip == null) return;
        modeStrip.removeAllViews();
        String[] labels = {"Swirl", "Dye", "Pull", "Push", "Spin", "Wall", "Erase", "Place"};
        for (int i = 0; i < labels.length; i++) {
            final int mode = i;
            boolean sel = (config.touchMode == mode);
            TextView tv = new TextView(this);
            tv.setText(labels[i]);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            tv.setTextColor(sel ? 0xFF141518 : 0xFFCFCBC2);
            tv.getPaint().setFakeBoldText(sel);
            tv.setPadding(dp(10), dp(7), dp(10), dp(7));
            GradientDrawable gd = new GradientDrawable();
            gd.setColor(sel ? 0xFFE8E4DA : 0x16EFECE4);
            gd.setCornerRadius(dp(15));
            tv.setBackground(gd);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.leftMargin = dp(4);
            tv.setOnClickListener(v -> {
                Haptics.tick(v);
                config.touchMode = mode;
                if (mode != FluidConfig.TOUCH_PLACE_OBJECT) selectField(-1);
                onConfigChanged();
                rebuildModeStrip();
            });
            modeStrip.addView(tv, lp);
        }
    }

    private void togglePanel(boolean open) {
        panelOpen = open;
        controlPanel.animate().cancel();
        if (panelScrim != null) panelScrim.animate().cancel();
        if (open) {
            objectInspector.setVisibility(View.GONE);
            controlPanel.refresh();
            bottomBar.setVisibility(View.GONE);
            if (panelScrim != null) {
                panelScrim.setVisibility(View.VISIBLE);
                panelScrim.setAlpha(0f);
                panelScrim.animate().alpha(1f).setDuration(200).start();
            }
            controlPanel.setVisibility(View.VISIBLE);
            controlPanel.setTranslationY(Math.max(dp(240), controlPanel.getHeight()));
            controlPanel.post(() -> {
                if (panelOpen) {
                    controlPanel.animate().translationY(0f).setDuration(240)
                            .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
                }
            });
        } else {
            float targetY = Math.max(dp(360), controlPanel.getHeight() > 0 ? controlPanel.getHeight() : dp(420));
            if (panelScrim != null) {
                panelScrim.animate().alpha(0f).setDuration(180)
                        .withEndAction(() -> {
                            if (!panelOpen) panelScrim.setVisibility(View.GONE);
                        }).start();
            }
            controlPanel.animate().translationY(targetY).setDuration(200)
                    .setInterpolator(new android.view.animation.AccelerateInterpolator())
                    .withEndAction(() -> {
                        if (!panelOpen) {
                            controlPanel.setVisibility(View.GONE);
                            controlPanel.setTranslationY(0f);
                        }
                    }).start();
            if (!zenMode && currentScreen == SCREEN_STUDIO) {
                bottomBar.setVisibility(View.VISIBLE);
                if (selectedFieldId != -1) selectField(selectedFieldId);
            }
            updateModeTitle();
            rebuildModeStrip();
        }
    }

    private void setZenMode(boolean enable) {
        zenMode = enable;
        if (enable) {
            panelOpen = false;
            controlPanel.animate().cancel();
            controlPanel.setTranslationY(0f);
            controlPanel.setVisibility(View.GONE);
            if (panelScrim != null) {
                panelScrim.animate().cancel();
                panelScrim.setAlpha(0f);
                panelScrim.setVisibility(View.GONE);
            }
            objectInspector.setVisibility(View.GONE);
            topBar.setVisibility(View.GONE);
            bottomBar.setVisibility(View.GONE);
            zenRestoreDot.setVisibility(View.VISIBLE);
            Toast.makeText(this, "Zen mode on • Double-tap or tap UI dot to exit", Toast.LENGTH_SHORT).show();
        } else {
            if (currentScreen == SCREEN_STUDIO) {
                topBar.setVisibility(View.VISIBLE);
                bottomBar.setVisibility(View.VISIBLE);
            }
            zenRestoreDot.setVisibility(View.GONE);
        }
        applyImmersive();
    }

    private void applyImmersive() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController ctrl = getWindow().getInsetsController();
            if (ctrl != null) {
                ctrl.hide(WindowInsets.Type.systemBars());
                ctrl.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_FULLSCREEN);
        }
    }

    // ---- Multi-Touch Input Router ----
    private boolean handleCanvasTouch(View v, MotionEvent e) {
        float vw = Math.max(1f, v.getWidth());
        float vh = Math.max(1f, v.getHeight());
        int action = e.getActionMasked();
        int idx = e.getActionIndex();

        switch (action) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN: {
                int pid = e.getPointerId(idx);
                float nx = e.getX(idx) / vw;
                float ny = 1f - (e.getY(idx) / vh);

                if (action == MotionEvent.ACTION_DOWN && zenMode) {
                    long now = System.currentTimeMillis();
                    if (now - lastTapMs < 320L) setZenMode(false);
                    lastTapMs = now;
                }

                PointerState ps = new PointerState();
                ps.x = nx; ps.y = ny;
                ps.startX = nx; ps.startY = ny;
                ps.colorSeed = (pid * 0.27f + (System.currentTimeMillis() % 1000) / 1000f) % 1f;
                ps.downTimeMs = System.currentTimeMillis();
                ps.moved = false;

                if (currentScreen == SCREEN_STUDIO && config.touchMode == FluidConfig.TOUCH_PLACE_OBJECT) {
                    FieldObject hit = findNearestField(nx, ny, 0.075f);
                    if (hit != null) {
                        ps.dragFieldId = hit.id;
                        selectField(hit.id);
                    } else if (fields.size() < 16) {
                        FieldObject nf = new FieldObject(
                                nextFieldId++, config.placeFieldType, nx, ny,
                                (float) (Math.PI * 0.5), 1.6f, 0.085f, config.fluidColor1);
                        fields.add(nf);
                        ps.dragFieldId = nf.id;
                        renderer.setFields(fields);
                        selectField(nf.id);
                        PresetStore.saveActiveState(this, config, fields);
                    } else {
                        Toast.makeText(this, "Max 16 field objects reached", Toast.LENGTH_SHORT).show();
                    }
                } else if (currentScreen == SCREEN_STUDIO && config.touchMode == FluidConfig.TOUCH_WALL) {
                    renderer.pushWallUndo();
                    if (config.wallTool == FluidConfig.WALL_FREEHAND) {
                        renderer.drawWallStroke(nx, ny, nx + 0.001f, ny, Math.max(0.018f, config.brushRadius * 2.8f));
                    }
                } else if (currentScreen == SCREEN_STUDIO && config.touchMode == FluidConfig.TOUCH_ERASE) {
                    renderer.pushWallUndo();
                    renderer.eraseWallStroke(nx, ny, nx + 0.001f, ny, Math.max(0.032f, config.brushRadius * 4.0f));
                } else {
                    if (config.funFireworks && currentScreen == SCREEN_STUDIO) {
                        renderer.triggerFirework(nx, ny);
                    } else {
                        float[] rgb = renderer.pickFluidColor(ps.colorSeed, 0.5f);
                        float dMul = config.dyeIntensity * (currentScreen == SCREEN_STUDIO ? 0.48f : 0.25f);
                        renderer.queueSplat(nx, ny, 0f, 0f, rgb[0] * dMul, rgb[1] * dMul, rgb[2] * dMul,
                                config.brushRadius, 0, 0f, config.touchMode == FluidConfig.TOUCH_DYE, false);
                        int pMode = config.touchMode == FluidConfig.TOUCH_ATTRACT ? ParticleEngine.TOUCH_ATTRACT
                                : (config.touchMode == FluidConfig.TOUCH_REPEL ? ParticleEngine.TOUCH_REPEL
                                : (config.touchMode == FluidConfig.TOUCH_VORTEX ? ParticleEngine.TOUCH_VORTEX
                                : ParticleEngine.TOUCH_SWIRL));
                        renderer.setParticleTouch(pid, nx, ny, 0f, 0f, pMode, config.particleTouchForce);
                        if (currentScreen == SCREEN_STUDIO && config.renderParticles()) {
                            boolean pOnly = (config.simMode == FluidConfig.SIM_PARTICLES_ONLY);
                            renderer.queueParticleSpawn(nx, ny, 0f, 0f,
                                    pOnly ? 20 : 12,
                                    pOnly ? 0.035f : 0.028f,
                                    pOnly ? 0.34f : 0.26f);
                        }
                    }
                }
                pointers.put(pid, ps);
                break;
            }
            case MotionEvent.ACTION_MOVE: {
                for (int i = 0; i < e.getPointerCount(); i++) {
                    int pid = e.getPointerId(i);
                    PointerState ps = pointers.get(pid);
                    if (ps == null) continue;
                    float nx = e.getX(i) / vw;
                    float ny = 1f - (e.getY(i) / vh);
                    float dx = nx - ps.x;
                    float dy = ny - ps.y;
                    if (Math.hypot(dx, dy) > 0.004f) ps.moved = true;

                    if (currentScreen == SCREEN_STUDIO && config.touchMode == FluidConfig.TOUCH_PLACE_OBJECT) {
                        if (ps.dragFieldId != -1) {
                            FieldObject f = findFieldById(ps.dragFieldId);
                            if (f != null) {
                                f.x = Math.max(0.02f, Math.min(0.98f, nx));
                                f.y = Math.max(0.02f, Math.min(0.98f, ny));
                                if (Math.hypot(dx, dy) > 0.005f &&
                                        (f.type == FieldObject.TYPE_EMITTER || f.type == FieldObject.TYPE_FAN)) {
                                    f.angle = (float) Math.atan2(dy, dx);
                                }
                                renderer.setFields(fields);
                            }
                        }
                    } else if (currentScreen == SCREEN_STUDIO && config.touchMode == FluidConfig.TOUCH_WALL) {
                        if (config.wallTool == FluidConfig.WALL_FREEHAND) {
                            renderer.drawWallStroke(ps.x, ps.y, nx, ny, Math.max(0.018f, config.brushRadius * 2.8f));
                        }
                    } else if (currentScreen == SCREEN_STUDIO && config.touchMode == FluidConfig.TOUCH_ERASE) {
                        renderer.eraseWallStroke(ps.x, ps.y, nx, ny, Math.max(0.032f, config.brushRadius * 4.0f));
                    } else if (currentScreen == SCREEN_STUDIO && config.touchMode == FluidConfig.TOUCH_ATTRACT) {
                        renderer.queueSplat(nx, ny, 0f, 0f, 0f, 0f, 0f,
                                config.brushRadius * 4.5f, 1, -config.forceStrength * 36f, false, true);
                        renderer.setParticleTouch(pid, nx, ny, dx, dy, ParticleEngine.TOUCH_ATTRACT, config.particleTouchForce * 1.25f);
                        if (config.renderParticles()) {
                            renderer.queueParticleSpawn(nx, ny, dx, dy, 4, 0.045f, 0.14f);
                        }
                    } else if (currentScreen == SCREEN_STUDIO && config.touchMode == FluidConfig.TOUCH_REPEL) {
                        renderer.queueSplat(nx, ny, 0f, 0f, 0f, 0f, 0f,
                                config.brushRadius * 4.5f, 1, config.forceStrength * 36f, false, true);
                        renderer.setParticleTouch(pid, nx, ny, dx, dy, ParticleEngine.TOUCH_REPEL, config.particleTouchForce * 1.25f);
                        if (config.renderParticles()) {
                            renderer.queueParticleSpawn(nx, ny, dx, dy, 5, 0.024f, 0.36f);
                        }
                    } else if (currentScreen == SCREEN_STUDIO && config.touchMode == FluidConfig.TOUCH_VORTEX) {
                        renderer.queueSplat(nx, ny, 0f, 0f, 0f, 0f, 0f,
                                config.brushRadius * 4.2f, 2, config.forceStrength * 42f, false, true);
                        renderer.setParticleTouch(pid, nx, ny, dx, dy, ParticleEngine.TOUCH_VORTEX, config.particleTouchForce * 1.25f);
                        if (config.renderParticles()) {
                            renderer.queueParticleSpawn(nx, ny, dx, dy, 5, 0.04f, 0.24f);
                        }
                    } else {
                        float forceScale = config.forceStrength * 850f;
                        float spd = (float) Math.hypot(dx, dy) * 35f;
                        float[] rgb = renderer.pickFluidColor(ps.colorSeed, spd);
                        float dMul = config.dyeIntensity * (0.22f + Math.min(0.48f, spd * 0.28f));
                        boolean dyeOnly = (config.touchMode == FluidConfig.TOUCH_DYE);
                        renderer.queueSplat(nx, ny, dx * forceScale, dy * forceScale,
                                rgb[0] * dMul, rgb[1] * dMul, rgb[2] * dMul,
                                config.brushRadius, 0, 0f, dyeOnly, false);
                        renderer.setParticleTouch(pid, nx, ny, dx, dy, ParticleEngine.TOUCH_SWIRL,
                                config.particleTouchForce * (0.75f + Math.min(1.4f, spd * 0.45f)));
                        if (currentScreen == SCREEN_STUDIO && config.renderParticles()) {
                            boolean pOnly = (config.simMode == FluidConfig.SIM_PARTICLES_ONLY);
                            int trailAmt = (pOnly ? 4 : 3) + Math.min(6, (int) (spd * 2.4f));
                            renderer.queueParticleSpawn(nx, ny, dx, dy,
                                    trailAmt, pOnly ? 0.022f : 0.018f, 0.16f + Math.min(0.28f, spd * 0.08f));
                        }
                    }
                    ps.x = nx;
                    ps.y = ny;
                }
                break;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP:
            case MotionEvent.ACTION_CANCEL: {
                int pid = e.getPointerId(idx);
                PointerState ps = pointers.get(pid);
                if (ps != null) {
                    if (currentScreen == SCREEN_STUDIO && config.touchMode == FluidConfig.TOUCH_WALL) {
                        if (config.wallTool == FluidConfig.WALL_LINE) {
                            renderer.drawWallStroke(ps.startX, ps.startY, ps.x, ps.y, Math.max(0.020f, config.brushRadius * 3.0f));
                        } else if (config.wallTool == FluidConfig.WALL_CIRCLE) {
                            float r = (float) Math.hypot(ps.x - ps.startX, ps.y - ps.startY);
                            renderer.drawWallCircle(ps.startX, ps.startY, Math.max(0.055f, r));
                        } else if (config.wallTool == FluidConfig.WALL_RECT) {
                            renderer.drawWallRect(ps.startX, ps.startY, ps.x, ps.y);
                        }
                    } else if (currentScreen == SCREEN_STUDIO && config.touchMode == FluidConfig.TOUCH_PLACE_OBJECT) {
                        PresetStore.saveActiveState(this, config, fields);
                    }
                    pointers.remove(pid);
                    renderer.clearParticleTouch(pid);
                }
                if (pointers.size() == 0) renderer.clearParticleTouch();
                break;
            }
        }
        return true;
    }

    private FieldObject findNearestField(float nx, float ny, float maxDist) {
        FieldObject best = null;
        float bestD = maxDist;
        for (FieldObject f : fields) {
            float d = (float) Math.hypot(f.x - nx, f.y - ny);
            if (d < bestD) { bestD = d; best = f; }
        }
        return best;
    }

    private FieldObject findFieldById(int id) {
        for (FieldObject f : fields) if (f.id == id) return f;
        return null;
    }

    private void removeFieldById(int id) {
        for (int i = fields.size() - 1; i >= 0; i--) {
            if (fields.get(i).id == id) { fields.remove(i); return; }
        }
    }

    // ---- ControlPanelView Callbacks ----
    @Override
    public void onConfigChanged() {
        renderer.setConfig(config);
        updateModeTitle();
        PresetStore.saveActiveState(this, config, fields);
    }

    @Override
    public void onApplyPreset(PresetStore.Preset preset) {
        FluidConfig nc = preset.config.copy();
        nc.paused = false;
        config = nc;
        Haptics.enabled = config.hapticsEnabled;
        renderer.setConfig(config);
        if (preset.isCustom && preset.fields != null) {
            fields.clear();
            for (FieldObject f : preset.fields) {
                fields.add(f.copy());
                if (f.id >= nextFieldId) nextFieldId = f.id + 1;
            }
            renderer.setFields(fields);
        }
        FrameLayout root = (FrameLayout) controlPanel.getParent();
        int idx = root.indexOfChild(controlPanel);
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) controlPanel.getLayoutParams();
        root.removeView(controlPanel);
        controlPanel = new ControlPanelView(this, config, fields, this);
        controlPanel.setScrimView(panelScrim);
        controlPanel.setBottomInset(lastBottomInsetPx);
        controlPanel.setVisibility(panelOpen ? View.VISIBLE : View.GONE);
        root.addView(controlPanel, idx, lp);

        PresetStore.saveActiveState(this, config, fields);
        updateModeTitle();
        rebuildModeStrip();
        renderer.triggerBurst(config.renderFluid() ? 3 : 1);
        Toast.makeText(this, "Preset: " + preset.name, Toast.LENGTH_SHORT).show();
    }

    @Override public void onSaveCustomPreset(String name) {
        PresetStore.saveCustomPreset(this, name, config, fields);
        Toast.makeText(this, "Saved \"" + name + "\"", Toast.LENGTH_SHORT).show();
    }

    @Override public void onDeleteCustomPreset(String name) {
        PresetStore.deleteCustomPreset(this, name);
        Toast.makeText(this, "Deleted \"" + name + "\"", Toast.LENGTH_SHORT).show();
    }

    @Override public void onStampTextRequested() {
        EditText input = new EditText(this);
        input.setHint("Type word or short text (e.g. FLOW)");
        input.setTextColor(0xFFEFECE4);
        input.setHintTextColor(0xFF8E8C85);
        input.setSingleLine(true);
        LinearLayout wrap = new LinearLayout(this);
        int p = dp(16);
        wrap.setPadding(p, dp(8), p, dp(4));
        wrap.addView(input, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("Stamp Text Obstacle")
                .setMessage("Fluid and particles will bounce and swirl around these letters.")
                .setView(wrap)
                .setPositiveButton("Stamp", (d, w) -> {
                    String txt = input.getText().toString().trim();
                    if (!txt.isEmpty()) {
                        renderer.stampTextWall(txt, 1.0f);
                        renderer.triggerBurst(2);
                        Toast.makeText(this, "Text wall added!", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Clear Walls", (d, w) -> renderer.clearWalls())
                .setNeutralButton("Cancel", null)
                .show();
    }

    @Override public void onUndoWall() {
        Toast.makeText(this, renderer.undoWall() ? "Undid last wall" : "Nothing to undo", Toast.LENGTH_SHORT).show();
    }

    @Override public void onStampDemoArena() {
        renderer.stampDemoArena();
        Toast.makeText(this, "Pinball bumper arena ready!", Toast.LENGTH_SHORT).show();
    }

    @Override public void onTriggerFirework() {
        float fx = 0.25f + (float) Math.random() * 0.50f;
        float fy = 0.30f + (float) Math.random() * 0.45f;
        renderer.triggerFirework(fx, fy);
    }

    @Override public void onClearWalls() {
        renderer.clearWalls();
        Toast.makeText(this, "Walls & text cleared", Toast.LENGTH_SHORT).show();
    }

    @Override public void onClearFluid() {
        renderer.clearFluid();
    }

    @Override public void onClearFields() {
        fields.clear();
        selectField(-1);
        renderer.setFields(fields);
        PresetStore.saveActiveState(this, config, fields);
        Toast.makeText(this, "Field objects cleared", Toast.LENGTH_SHORT).show();
    }

    @Override public void onResetParticles() {
        renderer.resetParticles();
    }

    @Override public void onAddDemoObjects() {
        fields.clear();
        fields.add(new FieldObject(nextFieldId++, FieldObject.TYPE_EMITTER, 0.22f, 0.28f, 0.78f, 1.4f, 0.08f, config.fluidColor1));
        fields.add(new FieldObject(nextFieldId++, FieldObject.TYPE_BLACK_HOLE, 0.50f, 0.52f, 0f, 1.5f, 0.13f, config.fluidColor2));
        fields.add(new FieldObject(nextFieldId++, FieldObject.TYPE_EMITTER, 0.78f, 0.72f, -2.35f, 1.4f, 0.08f, config.fluidColor3));
        config.showFieldIcons = true;
        renderer.setFields(fields);
        onConfigChanged();
        Toast.makeText(this, "Added 2 Emitters + Black Hole!", Toast.LENGTH_SHORT).show();
    }

    @Override public void onAudioToggleRequested(boolean enable) {
        if (enable) {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_AUDIO);
                return;
            }
            if (audioReactor.start()) {
                config.audioEnabled = true;
                onConfigChanged();
                Toast.makeText(this, "Mic reactive mode ON", Toast.LENGTH_SHORT).show();
            } else {
                config.audioEnabled = false;
                Toast.makeText(this, "Microphone unavailable", Toast.LENGTH_SHORT).show();
            }
        } else {
            config.audioEnabled = false;
            audioReactor.stop();
            onConfigChanged();
        }
        controlPanel.refresh();
    }

    @Override public void onLaunchLiveWallpaper() {
        PresetStore.saveActiveState(this, config, fields);
        try {
            Intent intent = new Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER);
            intent.putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                    new ComponentName(this, FluidWallpaperService.class));
            startActivity(intent);
        } catch (Exception e) {
            try {
                startActivity(new Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER));
            } catch (Exception ex) {
                Toast.makeText(this, "Live wallpapers are not supported on this launcher", Toast.LENGTH_SHORT).show();
            }
        }
    }

    @Override public void onResetDefaults() {
        fields.clear();
        selectField(-1);
        renderer.setFields(fields);
        renderer.clearWalls();
        onApplyPreset(PresetStore.getBuiltInPresets().get(0));
    }

    @Override public void onClosePanel() {
        togglePanel(false);
    }

    // ---- Screenshot ----
    private void takeScreenshot() {
        Toast.makeText(this, "Capturing snapshot…", Toast.LENGTH_SHORT).show();
        renderer.requestScreenshot(bmp -> runOnUiThread(() -> {
            if (bmp == null) { Toast.makeText(this, "Snapshot failed", Toast.LENGTH_SHORT).show(); return; }
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
                    checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                pendingScreenshot = bmp;
                requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_STORAGE);
                return;
            }
            saveBitmapToGallery(bmp);
        }));
    }

    private void saveBitmapToGallery(Bitmap bmp) {
        String name = "Fluidia_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".png";
        try {
            ContentResolver cr = getContentResolver();
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Images.Media.DISPLAY_NAME, name);
            cv.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                cv.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Fluidia");
                cv.put(MediaStore.Images.Media.IS_PENDING, 1);
            }
            Uri uri = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
            if (uri != null) {
                try (OutputStream os = cr.openOutputStream(uri)) {
                    if (os != null) bmp.compress(Bitmap.CompressFormat.PNG, 100, os);
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cv.clear();
                    cv.put(MediaStore.Images.Media.IS_PENDING, 0);
                    cr.update(uri, cv, null, null);
                }
                Toast.makeText(this, "Saved to Pictures/Fluidia/" + name, Toast.LENGTH_SHORT).show();
            }
        } catch (Exception e) {
            Toast.makeText(this, "Could not save: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        } finally {
            bmp.recycle();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_AUDIO) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                config.audioEnabled = audioReactor.start();
                onConfigChanged();
                Toast.makeText(this, "Mic reactive mode ON", Toast.LENGTH_SHORT).show();
            } else {
                config.audioEnabled = false;
                Toast.makeText(this, "Mic permission denied", Toast.LENGTH_SHORT).show();
            }
            controlPanel.refresh();
        } else if (requestCode == REQ_STORAGE && pendingScreenshot != null) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                saveBitmapToGallery(pendingScreenshot);
            } else {
                pendingScreenshot.recycle();
            }
            pendingScreenshot = null;
        }
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event.sensor.getType() != Sensor.TYPE_ACCELEROMETER) return;
        float ax = event.values[0], ay = event.values[1], az = event.values[2];
        smoothAx = smoothAx * 0.8f + ax * 0.2f;
        smoothAy = smoothAy * 0.8f + ay * 0.2f;
        renderer.setTiltGravity(-smoothAx * 0.18f, -smoothAy * 0.18f);
        if (homeMenu != null && currentScreen == SCREEN_HOME) {
            homeMenu.setTilt(-smoothAx / 6.5f, smoothAy / 6.5f);
        }
        if (currentScreen == SCREEN_STUDIO && config.shakeBurstEnabled) {
            float mag = (float) Math.sqrt(ax * ax + ay * ay + az * az) - SensorManager.GRAVITY_EARTH;
            long now = System.currentTimeMillis();
            if (Math.abs(mag) > 12.5f && (now - lastShakeMs) > 650L) {
                lastShakeMs = now;
                renderer.triggerBurst(4);
            }
        }
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    @Override
    protected void onResume() {
        super.onResume();
        if (renderer != null) renderer.resetFrameTimer();
        glView.onResume();
        if (homeMenu != null && currentScreen == SCREEN_HOME) homeMenu.start();
        if (sensorManager != null && accelerometer != null) {
            sensorManager.registerListener(this, accelerometer, SensorManager.SENSOR_DELAY_GAME);
        }
        if (config.audioEnabled && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            audioReactor.start();
        }
        applyImmersive();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (sensorManager != null) sensorManager.unregisterListener(this);
        audioReactor.stop();
        if (homeMenu != null) homeMenu.stop();
        if (timerOverlay != null) timerOverlay.stop();
        PresetStore.saveActiveState(this, config, fields);
        glView.onPause();
    }

    private void handleBackAction() {
        if (panelOpen) {
            togglePanel(false);
        } else if (zenMode) {
            setZenMode(false);
        } else if (currentScreen != SCREEN_HOME) {
            showScreen(SCREEN_HOME);
        } else {
            finish();
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        handleBackAction();
    }

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }
}
