package com.fluidmotion.app;

import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import java.util.List;
import java.util.Locale;

public class ControlPanelView extends LinearLayout {
    public interface Callbacks {
        void onConfigChanged();
        void onApplyPreset(PresetStore.Preset preset);
        void onSaveCustomPreset(String name);
        void onDeleteCustomPreset(String name);
        void onStampTextRequested();
        void onUndoWall();
        void onStampDemoArena();
        void onTriggerFirework();
        void onClearWalls();
        void onClearFluid();
        void onClearFields();
        void onResetParticles();
        void onAddDemoObjects();
        void onAudioToggleRequested(boolean enable);
        void onLaunchLiveWallpaper();
        void onResetDefaults();
        void onClosePanel();
    }

    public static final int TAB_PRESETS = 0;
    public static final int TAB_COLORS = 1;
    public static final int TAB_OPACITY = 2;
    public static final int TAB_FLUID = 3;
    public static final int TAB_PARTICLES = 4;
    public static final int TAB_TOUCH_OBJ = 5;
    public static final int TAB_FUN_FX = 6;

    private static final String[] TABS = {
            "Looks", "Color", "Depth", "Fluid", "Particles", "Objects", "More"
    };

    private final Context ctx;
    private final FluidConfig config;
    private final Callbacks cb;
    private final List<FieldObject> fields;
    private int activeTab = 0;

    private final LinearLayout tabBar;
    private final LinearLayout contentContainer;
    private final ScrollView contentScroll;
    private final GradientDrawable panelBg;
    private View scrimView;
    private int bottomInsetPx = 0;

    private float dragStartY = 0f;
    private float dragLastY = 0f;
    private long dragLastMs = 0L;
    private float dragVelY = 0f;
    private boolean draggingHandle = false;

    public ControlPanelView(Context ctx, FluidConfig config, List<FieldObject> fields, Callbacks cb) {
        super(ctx);
        this.ctx = ctx;
        this.config = config;
        this.fields = fields;
        this.cb = cb;

        setOrientation(VERTICAL);
        setClickable(true); // Never leak taps through the sheet onto the canvas behind it
        panelBg = new GradientDrawable();
        panelBg.setCornerRadii(new float[]{dp(22), dp(22), dp(22), dp(22), 0, 0, 0, 0});
        panelBg.setStroke(dp(1), 0x26EFECE4);
        applyUiOpacity();
        setBackground(panelBg);
        bottomInsetPx = dp(14);
        setPadding(dp(12), dp(2), dp(12), bottomInsetPx);

        // Generous 44dp Handle / drag bar (tap OR swipe down to close!) + Done button
        FrameLayout topHandle = new FrameLayout(ctx);
        topHandle.setMinimumHeight(dp(44));
        topHandle.setPadding(dp(4), 0, dp(4), 0);

        View pill = new View(ctx);
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setColor(0x5CEFECE4);
        pillBg.setCornerRadius(dp(3));
        pill.setBackground(pillBg);
        FrameLayout.LayoutParams pillLp = new FrameLayout.LayoutParams(dp(46), dp(4));
        pillLp.gravity = Gravity.CENTER;
        topHandle.addView(pill, pillLp);

        TextView closeBtn = new TextView(ctx);
        closeBtn.setText("Done");
        closeBtn.setTextColor(0xFFE8E4DA);
        closeBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        closeBtn.setPadding(dp(12), dp(8), dp(6), dp(8));
        closeBtn.setOnClickListener(v -> { Haptics.soft(v); cb.onClosePanel(); });
        FrameLayout.LayoutParams cr = new FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        cr.gravity = Gravity.END | Gravity.CENTER_VERTICAL;
        topHandle.addView(closeBtn, cr);

        // Drag-down or tap anywhere on the handle bar to close the Tune sheet
        topHandle.setOnTouchListener((v, ev) -> {
            switch (ev.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    animate().cancel();
                    dragStartY = ev.getRawY();
                    dragLastY = dragStartY;
                    dragLastMs = System.currentTimeMillis();
                    dragVelY = 0f;
                    draggingHandle = false;
                    return true;
                case android.view.MotionEvent.ACTION_MOVE: {
                    float rawY = ev.getRawY();
                    float dy = rawY - dragStartY;
                    long now = System.currentTimeMillis();
                    long dtMs = Math.max(1L, now - dragLastMs);
                    dragVelY = (rawY - dragLastY) / dtMs; // px/ms
                    dragLastY = rawY;
                    dragLastMs = now;
                    if (Math.abs(dy) > dp(6)) draggingHandle = true;
                    float ty = Math.max(0f, dy);
                    setTranslationY(ty);
                    if (scrimView != null) {
                        float h = Math.max(1f, getHeight());
                        scrimView.setAlpha(Math.max(0f, 1f - ty / h));
                    }
                    return true;
                }
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL: {
                    float dy = ev.getRawY() - dragStartY;
                    if (!draggingHandle || dy > dp(68) || dragVelY > 0.65f) {
                        Haptics.soft(v);
                        cb.onClosePanel();
                    } else {
                        animate().translationY(0f).setDuration(180).start();
                        if (scrimView != null) scrimView.animate().alpha(1f).setDuration(180).start();
                    }
                    draggingHandle = false;
                    return true;
                }
            }
            return false;
        });

        addView(topHandle, new LayoutParams(LayoutParams.MATCH_PARENT, dp(44)));

        // Tab Bar
        HorizontalScrollView tabScroll = new HorizontalScrollView(ctx);
        tabScroll.setHorizontalScrollBarEnabled(false);
        tabBar = new LinearLayout(ctx);
        tabBar.setOrientation(HORIZONTAL);
        tabBar.setPadding(0, dp(2), 0, dp(8));
        tabScroll.addView(tabBar);
        addView(tabScroll, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        View tabDivider = new View(ctx);
        tabDivider.setBackgroundColor(0x16EFECE4);
        LayoutParams divLp = new LayoutParams(LayoutParams.MATCH_PARENT, 1);
        divLp.bottomMargin = dp(4);
        addView(tabDivider, divLp);

        // Scrollable Tab Content
        contentScroll = new ScrollView(ctx);
        contentScroll.setVerticalScrollBarEnabled(false);
        contentContainer = new LinearLayout(ctx);
        contentContainer.setOrientation(VERTICAL);
        contentContainer.setPadding(dp(2), dp(4), dp(2), dp(14));
        contentScroll.addView(contentContainer);
        addView(contentScroll, new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f));

        rebuildTabs();
        rebuildContent();
    }

    public void setScrimView(View scrim) {
        this.scrimView = scrim;
    }

    public void setBottomInset(int insetPx) {
        this.bottomInsetPx = Math.max(dp(12), insetPx);
        setPadding(dp(12), dp(2), dp(12), bottomInsetPx);
    }

    public void applyUiOpacity() {
        int a = Math.round(Math.max(0.35f, Math.min(1f, config.uiOpacity)) * 234f);
        panelBg.setColor(Color.argb(a, 14, 15, 19));
    }

    public void setActiveTab(int tab) {
        activeTab = Math.max(0, Math.min(TABS.length - 1, tab));
        rebuildTabs();
        rebuildContent();
        if (contentScroll != null) contentScroll.scrollTo(0, 0);
    }

    public void refresh() {
        applyUiOpacity();
        rebuildTabs();
        rebuildContent();
    }

    private void rebuildTabs() {
        tabBar.removeAllViews();
        for (int i = 0; i < TABS.length; i++) {
            final int idx = i;
            TextView tv = new TextView(ctx);
            tv.setText(TABS[i]);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            boolean sel = (i == activeTab);
            tv.setTextColor(sel ? 0xFF141518 : 0xFFC2BFB7);
            tv.getPaint().setFakeBoldText(sel);
            tv.setPadding(dp(14), dp(7), dp(14), dp(7));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(sel ? 0xFFE8E4DA : 0x16EFECE4);
            bg.setCornerRadius(dp(18));
            tv.setBackground(bg);
            LayoutParams lp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.leftMargin = dp(6);
            tv.setOnClickListener(v -> {
                Haptics.tick(v);
                activeTab = idx;
                rebuildTabs();
                rebuildContent();
                if (contentScroll != null) contentScroll.scrollTo(0, 0);
            });
            tabBar.addView(tv, lp);
        }
    }

    private void rebuildContent() {
        contentContainer.removeAllViews();
        switch (activeTab) {
            case 0: buildPresetsTab(); break;
            case 1: buildColorsTab(); break;
            case 2: buildOpacityTab(); break;
            case 3: buildFluidTab(); break;
            case 4: buildParticlesTab(); break;
            case 5: buildTouchAndObjectsTab(); break;
            case 6: buildFxAndAudioTab(); break;
        }
    }

    // ---- TAB 0: PRESETS ----
    private void buildPresetsTab() {
        addSectionTitle("Simulation Mode");
        addChipRow("Choose Engine",
                new String[]{"Fluid Only", "Particles Only", "Fluid + Particles"},
                config.simMode,
                idx -> { config.simMode = idx; cb.onConfigChanged(); rebuildContent(); });

        addActionButton("Save Preset", 0xFFE8E4DA, 0xFF141518, v -> {
            EditText input = new EditText(ctx);
            input.setHint("Preset name (e.g. Mystic Swirl)");
            input.setTextColor(0xFFEFECE4);
            input.setHintTextColor(0xFF8E8C85);
            input.setSingleLine(true);
            int p = dp(16);
            LinearLayout wrap = new LinearLayout(ctx);
            wrap.setPadding(p, dp(8), p, dp(4));
            wrap.addView(input, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
            new AlertDialog.Builder(ctx, android.R.style.Theme_Material_Dialog_Alert)
                    .setTitle("Save Custom Preset")
                    .setView(wrap)
                    .setPositiveButton("Save", (d, w) -> {
                        String name = input.getText().toString().trim();
                        if (!name.isEmpty()) {
                            cb.onSaveCustomPreset(name);
                            rebuildContent();
                        }
                    })
                    .setNegativeButton("Cancel", null)
                    .show();
        });

        List<PresetStore.Preset> custom = PresetStore.loadCustomPresets(ctx);
        if (!custom.isEmpty()) {
            addSectionTitle("Your Custom Presets");
            for (PresetStore.Preset p : custom) {
                addPresetRow(p);
            }
        }

        addSectionTitle("Built-In Presets");
        List<PresetStore.Preset> builtIn = PresetStore.getBuiltInPresets();
        for (int i = 0; i < builtIn.size(); i += 2) {
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(HORIZONTAL);
            LayoutParams rlp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = dp(8);
            row.addView(makePresetCard(builtIn.get(i)), new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
            View gap = new View(ctx);
            row.addView(gap, new LayoutParams(dp(8), 1));
            if (i + 1 < builtIn.size()) {
                row.addView(makePresetCard(builtIn.get(i + 1)), new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
            } else {
                row.addView(new View(ctx), new LayoutParams(0, 1, 1f));
            }
            contentContainer.addView(row, rlp);
        }
    }

    private View makePresetCard(PresetStore.Preset p) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(10), dp(10), dp(10), dp(10));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x18EFECE4);
        bg.setCornerRadius(dp(14));
        bg.setStroke(dp(1), 0x18EFECE4);
        card.setBackground(bg);

        View swatch = new View(ctx);
        GradientDrawable sd = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{p.config.bgColor, p.config.fluidColor1, p.config.fluidColor2, p.config.fluidColor3});
        sd.setCornerRadius(dp(10));
        swatch.setBackground(sd);
        card.addView(swatch, new LayoutParams(dp(36), dp(36)));

        LinearLayout texts = new LinearLayout(ctx);
        texts.setOrientation(VERTICAL);
        texts.setPadding(dp(10), 0, 0, 0);
        TextView n = new TextView(ctx);
        n.setText(p.name);
        n.setTextColor(0xFFEFECE4);
        n.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        n.getPaint().setFakeBoldText(true);
        n.setSingleLine(true);
        TextView s = new TextView(ctx);
        s.setText(p.subtitle);
        s.setTextColor(0xFF9C9A93);
        s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        s.setSingleLine(true);
        texts.addView(n);
        texts.addView(s);
        card.addView(texts, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        card.setOnClickListener(v -> {
            cb.onApplyPreset(p);
            refresh();
        });
        return card;
    }

    private void addPresetRow(PresetStore.Preset p) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(8), dp(8), dp(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x1AEFECE4);
        bg.setCornerRadius(dp(12));
        row.setBackground(bg);
        LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(6);

        View sw = new View(ctx);
        GradientDrawable sd = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{p.config.fluidColor1, p.config.fluidColor2, p.config.fluidColor3});
        sd.setCornerRadius(dp(6));
        sw.setBackground(sd);
        row.addView(sw, new LayoutParams(dp(26), dp(26)));

        TextView tv = new TextView(ctx);
        tv.setText(p.name);
        tv.setTextColor(0xFFEFECE4);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        tv.setPadding(dp(10), 0, 0, 0);
        row.addView(tv, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        TextView del = new TextView(ctx);
        del.setText("Delete");
        del.setTextColor(0xFFD8A29A);
        del.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        del.setPadding(dp(10), dp(6), dp(10), dp(6));
        del.setOnClickListener(v -> {
            cb.onDeleteCustomPreset(p.name);
            rebuildContent();
        });
        row.addView(del);
        row.setOnClickListener(v -> {
            cb.onApplyPreset(p);
            refresh();
        });
        contentContainer.addView(row, lp);
    }

    // ---- TAB 1: COLORS ----
    private void buildColorsTab() {
        addSectionTitle("Background");
        addColorRow("Background Color", config.bgColor, c -> { config.bgColor = c; cb.onConfigChanged(); rebuildContent(); });
        addSwitchRow("Background Gradient Glow", config.bgGradientEnabled, v -> { config.bgGradientEnabled = v; cb.onConfigChanged(); });
        if (config.bgGradientEnabled) {
            addColorRow("Center Gradient Color", config.bgColor2, c -> { config.bgColor2 = c; cb.onConfigChanged(); rebuildContent(); });
        }

        addSectionTitle("Fluid Color");
        addChipRow("Color Mode",
                new String[]{"Single", "Dual", "Tri", "Rainbow", "Speed"},
                config.fluidColorMode,
                idx -> { config.fluidColorMode = idx; cb.onConfigChanged(); rebuildContent(); });
        addColorRow("Fluid Primary Color", config.fluidColor1, c -> { config.fluidColor1 = c; cb.onConfigChanged(); rebuildContent(); });
        if (config.fluidColorMode == FluidConfig.COLOR_DUAL || config.fluidColorMode == FluidConfig.COLOR_TRI || config.fluidColorMode == FluidConfig.COLOR_SPEED) {
            addColorRow("Fluid Secondary Color", config.fluidColor2, c -> { config.fluidColor2 = c; cb.onConfigChanged(); rebuildContent(); });
        }
        if (config.fluidColorMode == FluidConfig.COLOR_TRI || config.fluidColorMode == FluidConfig.COLOR_SPEED) {
            addColorRow("Fluid Accent Color", config.fluidColor3, c -> { config.fluidColor3 = c; cb.onConfigChanged(); rebuildContent(); });
        }
        addChipRow("Blend Mode",
                new String[]{"Additive", "Normal", "Screen"},
                config.blendMode,
                idx -> { config.blendMode = idx; cb.onConfigChanged(); rebuildContent(); });

        addSectionTitle("Object & Particle Colors");
        addChipRow("Particle Color Mode",
                new String[]{"Object", "Fluid", "Speed", "Rainbow"},
                config.particleColorMode,
                idx -> { config.particleColorMode = idx; cb.onConfigChanged(); rebuildContent(); });
        addColorRow("Particle / Object Color", config.particleColor, c -> { config.particleColor = c; cb.onConfigChanged(); rebuildContent(); });
        addColorRow("Wall & Text Color", config.wallColor, c -> { config.wallColor = c; cb.onConfigChanged(); rebuildContent(); });
        addColorRow("Field Object Icon Tint", config.fieldColor, c -> { config.fieldColor = c; cb.onConfigChanged(); rebuildContent(); });
    }

    // ---- TAB 2: OPACITY ----
    private void buildOpacityTab() {
        addSectionTitle("Brightness & Opacity");
        addSlider("Fluid Brightness", config.brightness, 0.10f, 1.50f, "%.0f%%", 100f, v -> { config.brightness = v; cb.onConfigChanged(); });
        addSlider("Particle Brightness", config.particleBrightness, 0.10f, 1.50f, "%.0f%%", 100f, v -> { config.particleBrightness = v; cb.onConfigChanged(); });
        addSlider("Fluid Opacity", config.fluidOpacity, 0.05f, 1.0f, "%.0f%%", 100f, v -> { config.fluidOpacity = v; cb.onConfigChanged(); });
        addSlider("Particle Opacity", config.particleOpacity, 0.0f, 1.0f, "%.0f%%", 100f, v -> { config.particleOpacity = v; cb.onConfigChanged(); });
        addSlider("Wall & Text Opacity", config.wallOpacity, 0.0f, 1.0f, "%.0f%%", 100f, v -> { config.wallOpacity = v; cb.onConfigChanged(); });
        addSlider("Field Object Icons Opacity", config.fieldOpacity, 0.0f, 1.0f, "%.0f%%", 100f, v -> { config.fieldOpacity = v; cb.onConfigChanged(); });
        addSectionTitle("Interface");
        addSlider("Control Panel Opacity", config.uiOpacity, 0.35f, 1.0f, "%.0f%%", 100f, v -> {
            config.uiOpacity = v;
            applyUiOpacity();
            cb.onConfigChanged();
        });
    }

    // ---- TAB 3: FLUID PHYSICS ----
    private void buildFluidTab() {
        addSectionTitle("Core Fluid Properties");
        addSlider("Viscosity (Momentum)", config.velocityDissipation, 0.90f, 0.999f, "%.3f", 1f, v -> { config.velocityDissipation = v; cb.onConfigChanged(); });
        addSlider("Dye Persistence (Fade)", config.dyeDissipation, 0.90f, 0.9995f, "%.3f", 1f, v -> { config.dyeDissipation = v; cb.onConfigChanged(); });
        addSlider("Vorticity (Swirl)", config.vorticity, 0f, 65f, "%.0f", 1f, v -> { config.vorticity = v; cb.onConfigChanged(); });
        addSlider("Diffusion (Spread)", config.diffusion, 0f, 1.0f, "%.2f", 1f, v -> { config.diffusion = v; cb.onConfigChanged(); });
        addSlider("Pressure", config.pressure, 0f, 1.0f, "%.2f", 1f, v -> { config.pressure = v; cb.onConfigChanged(); });
        addSlider("Pressure Iterations", config.pressureIterations, 6f, 40f, "%.0f", 1f, v -> { config.pressureIterations = Math.round(v); cb.onConfigChanged(); });

        addSectionTitle("Forces & Environment");
        addSlider("Buoyancy (Rise / Sink)", config.buoyancy, -2.0f, 2.0f, "%.2f", 1f, v -> { config.buoyancy = v; cb.onConfigChanged(); });
        addSlider("Gravity X", config.gravityX, -2.0f, 2.0f, "%.2f", 1f, v -> { config.gravityX = v; cb.onConfigChanged(); });
        addSlider("Gravity Y", config.gravityY, -2.0f, 2.0f, "%.2f", 1f, v -> { config.gravityY = v; cb.onConfigChanged(); });
        addSlider("Turbulence (Curl Noise)", config.turbulence, 0f, 4.0f, "%.2f", 1f, v -> { config.turbulence = v; cb.onConfigChanged(); });
        addSlider("Turbulence Scale", config.turbulenceScale, 0.6f, 6.0f, "%.1f", 1f, v -> { config.turbulenceScale = v; cb.onConfigChanged(); });
        addSlider("Simulation Speed", config.timeScale, 0.1f, 2.2f, "%.2fx", 1f, v -> { config.timeScale = v; cb.onConfigChanged(); });

        addSectionTitle("Performance & Quality");
        addChipRow("Grid Resolution",
                new String[]{"Low", "Medium", "High", "Ultra"},
                config.simResolution,
                idx -> { config.simResolution = idx; cb.onConfigChanged(); rebuildContent(); });

        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(HORIZONTAL);
        LayoutParams rlp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(6);
        Button pauseBtn = makeSmallBtn(config.paused ? "Resume" : "Pause", 0x1AEFECE4, 0xFFEFECE4, v -> {
            config.paused = !config.paused;
            cb.onConfigChanged();
            rebuildContent();
        });
        Button clearBtn = makeSmallBtn("Clear Fluid", 0x22D8A29A, 0xFFE2B8B0, v -> cb.onClearFluid());
        row.addView(pauseBtn, new LayoutParams(0, dp(38), 1f));
        row.addView(new View(ctx), new LayoutParams(dp(8), 1));
        row.addView(clearBtn, new LayoutParams(0, dp(38), 1f));
        contentContainer.addView(row, rlp);
    }

    // ---- TAB 4: PARTICLES ----
    private void buildParticlesTab() {
        addChipRow("Mode (Particles Only = No Fluid Smoke)",
                new String[]{"Fluid Only", "Particles Only", "Hybrid"},
                config.simMode,
                idx -> { config.simMode = idx; cb.onConfigChanged(); rebuildContent(); });
        addSwitchRow("Enable Particles (in Hybrid Mode)", config.particlesEnabled, v -> { config.particlesEnabled = v; cb.onConfigChanged(); });
        addChipRow("Particle Shape",
                new String[]{"Dot", "Streak", "Bubble", "Diamond", "Star", "Tri"},
                config.particleShape,
                idx -> { config.particleShape = idx; cb.onConfigChanged(); rebuildContent(); });
        addSlider("Particle Count", config.particleCount, 100f, 6000f, "%.0f", 1f, v -> { config.particleCount = Math.round(v); cb.onConfigChanged(); });
        addSlider("Particle Size", config.particleSize, 1.0f, 12.0f, "%.1f", 1f, v -> { config.particleSize = v; cb.onConfigChanged(); });
        addSlider("Particle Brightness", config.particleBrightness, 0.10f, 1.50f, "%.0f%%", 100f, v -> { config.particleBrightness = v; cb.onConfigChanged(); });
        addSlider("Touch Force (Particles)", config.particleTouchForce, 1.0f, 12.0f, "%.1f", 1f, v -> { config.particleTouchForce = v; cb.onConfigChanged(); });
        addSlider("Wall Bounce", config.particleBounce, 0.10f, 0.98f, "%.0f%%", 100f, v -> { config.particleBounce = v; cb.onConfigChanged(); });
        addSlider("Fluid Coupling", config.particleFluidCoupling, 0f, 2.2f, "%.2f", 1f, v -> { config.particleFluidCoupling = v; cb.onConfigChanged(); });
        addSlider("Particle Drag", config.particleDrag, 0.85f, 0.995f, "%.3f", 1f, v -> { config.particleDrag = v; cb.onConfigChanged(); });
        addSlider("Particle Gravity", config.particleGravity, -1.0f, 1.0f, "%.2f", 1f, v -> { config.particleGravity = v; cb.onConfigChanged(); });
        addSlider("Particle Glow", config.particleGlow, 0f, 1.0f, "%.0f%%", 100f, v -> { config.particleGlow = v; cb.onConfigChanged(); });
        addActionButton("Reshuffle Particles", 0x1AEFECE4, 0xFFEFECE4, v -> cb.onResetParticles());
    }

    // ---- TAB 5: WALLS & OBJECTS ----
    private void buildTouchAndObjectsTab() {
        addSectionTitle("Touch Controls");
        addChipRow("Touch Mode",
                new String[]{"Swirl", "Dye", "Attract", "Repel", "Vortex", "Wall", "Erase", "Object"},
                config.touchMode,
                idx -> { config.touchMode = idx; cb.onConfigChanged(); rebuildContent(); });
        addSlider("Brush / Splat Size", config.brushRadius, 0.002f, 0.04f, "%.4f", 1f, v -> { config.brushRadius = v; cb.onConfigChanged(); });
        addSlider("Force Strength", config.forceStrength, 0.5f, 20f, "%.1f", 1f, v -> { config.forceStrength = v; cb.onConfigChanged(); });
        addSlider("Dye Intensity", config.dyeIntensity, 0.10f, 2.0f, "%.2f", 1f, v -> { config.dyeIntensity = v; cb.onConfigChanged(); });

        addSectionTitle("Walls, Shapes & Custom Text");
        addChipRow("Wall Tool (in Wall mode)",
                new String[]{"Freehand", "Line", "Circle Bumper", "Rect Block"},
                config.wallTool,
                idx -> {
                    config.wallTool = idx;
                    config.touchMode = FluidConfig.TOUCH_WALL;
                    cb.onConfigChanged();
                    rebuildContent();
                });
        addChipRow("Wall Style",
                new String[]{"Solid Bevel", "Neon Glow", "Frosted Glass"},
                config.wallStyle,
                idx -> { config.wallStyle = idx; cb.onConfigChanged(); rebuildContent(); });

        LinearLayout wallRow = new LinearLayout(ctx);
        wallRow.setOrientation(HORIZONTAL);
        LayoutParams wlp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        wlp.bottomMargin = dp(6);
        wallRow.addView(makeSmallBtn("Stamp Text", 0x1CEFECE4, 0xFFEAE7DF, v -> cb.onStampTextRequested()),
                new LayoutParams(0, dp(36), 1f));
        wallRow.addView(new View(ctx), new LayoutParams(dp(6), 1));
        wallRow.addView(makeSmallBtn("Arena", 0x1EEFECE4, 0xFFEAE7DF, v -> cb.onStampDemoArena()),
                new LayoutParams(0, dp(36), 1f));
        contentContainer.addView(wallRow, wlp);

        LinearLayout wallRow2 = new LinearLayout(ctx);
        wallRow2.setOrientation(HORIZONTAL);
        LayoutParams wlp2 = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        wlp2.bottomMargin = dp(8);
        wallRow2.addView(makeSmallBtn("Undo Wall", 0x1AEFECE4, 0xFFEAE7DF, v -> cb.onUndoWall()),
                new LayoutParams(0, dp(36), 1f));
        wallRow2.addView(new View(ctx), new LayoutParams(dp(6), 1));
        wallRow2.addView(makeSmallBtn("Clear Walls", 0x22D8A29A, 0xFFE2B8B0, v -> cb.onClearWalls()),
                new LayoutParams(0, dp(36), 1f));
        contentContainer.addView(wallRow2, wlp2);

        addSectionTitle("Placeable Field Objects (" + fields.size() + "/16)");
        addChipRow("Tap to place • Tap object to select/edit",
                FieldObject.TYPE_SHORT,
                config.placeFieldType,
                idx -> {
                    config.placeFieldType = idx;
                    config.touchMode = FluidConfig.TOUCH_PLACE_OBJECT;
                    cb.onConfigChanged();
                    rebuildContent();
                });
        addSwitchRow("Show Object Icons", config.showFieldIcons, v -> { config.showFieldIcons = v; cb.onConfigChanged(); });

        LinearLayout objRow = new LinearLayout(ctx);
        objRow.setOrientation(HORIZONTAL);
        LayoutParams olp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        olp.bottomMargin = dp(8);
        objRow.addView(makeSmallBtn("Sample Setup", 0x1EEFECE4, 0xFFEAE7DF, v -> { cb.onAddDemoObjects(); rebuildContent(); }),
                new LayoutParams(0, dp(36), 1f));
        objRow.addView(new View(ctx), new LayoutParams(dp(8), 1));
        objRow.addView(makeSmallBtn("Clear Objects", 0x1CEFECE4, 0xFFCFCBC2, v -> { cb.onClearFields(); rebuildContent(); }),
                new LayoutParams(0, dp(36), 1f));
        contentContainer.addView(objRow, olp);

        addSectionTitle("Motion & Idle Flow");
        addSwitchRow("Tilt Gravity (Accelerometer)", config.tiltEnabled, v -> { config.tiltEnabled = v; cb.onConfigChanged(); });
        if (config.tiltEnabled) {
            addSlider("Tilt Sensitivity", config.tiltSensitivity, 0.2f, 3.0f, "%.1fx", 1f, v -> { config.tiltSensitivity = v; cb.onConfigChanged(); });
        }
        addSwitchRow("Shake for Fluid Burst", config.shakeBurstEnabled, v -> { config.shakeBurstEnabled = v; cb.onConfigChanged(); });
        addSwitchRow("Auto-Motion (Off = Touch Only)", config.autoMotion, v -> { config.autoMotion = v; cb.onConfigChanged(); rebuildContent(); });
        if (config.autoMotion) {
            addSlider("Auto-Motion Intensity", config.autoMotionIntensity, 0.1f, 2.5f, "%.2f", 1f, v -> { config.autoMotionIntensity = v; cb.onConfigChanged(); });
            addSlider("Auto-Motion Speed", config.autoMotionSpeed, 0.2f, 2.5f, "%.2fx", 1f, v -> { config.autoMotionSpeed = v; cb.onConfigChanged(); });
        }
    }

    // ---- TAB 6: FUN, FX & AUDIO ----
    private void buildFxAndAudioTab() {
        addSectionTitle("Play");
        addSwitchRow("Fireworks on Tap", config.funFireworks, v -> { config.funFireworks = v; cb.onConfigChanged(); });
        addSwitchRow("Rain / Drops", config.funRain, v -> { config.funRain = v; cb.onConfigChanged(); });
        addSwitchRow("Pulse Wave", config.funPulse, v -> { config.funPulse = v; cb.onConfigChanged(); });
        LinearLayout funRow = new LinearLayout(ctx);
        funRow.setOrientation(HORIZONTAL);
        LayoutParams flp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        flp.bottomMargin = dp(8);
        funRow.addView(makeSmallBtn("Burst", 0x28EFECE4, 0xFFF3F0E8, v -> cb.onTriggerFirework()),
                new LayoutParams(0, dp(36), 1f));
        funRow.addView(new View(ctx), new LayoutParams(dp(8), 1));
        funRow.addView(makeSmallBtn("Arena", 0x1EEFECE4, 0xFFEAE7DF, v -> cb.onStampDemoArena()),
                new LayoutParams(0, dp(36), 1f));
        contentContainer.addView(funRow, flp);

        addSectionTitle("Visual Effects");
        addSlider("Bloom / Glow Intensity", config.bloomIntensity, 0f, 1.5f, "%.2f", 1f, v -> { config.bloomIntensity = v; cb.onConfigChanged(); });
        addSwitchRow("3D Liquid Specular Shading", config.shadingEnabled, v -> { config.shadingEnabled = v; cb.onConfigChanged(); });
        if (config.shadingEnabled) {
            addSlider("Shading Depth", config.shadingStrength, 0.1f, 2.2f, "%.2f", 1f, v -> { config.shadingStrength = v; cb.onConfigChanged(); });
        }
        addSlider("Edge Contrast", config.edgeContrast, 0.5f, 2.0f, "%.2f", 1f, v -> { config.edgeContrast = v; cb.onConfigChanged(); });
        addChipRow("Mirror Symmetry",
                new String[]{"None", "Mirror X", "Mirror Y", "Quad", "Kaleido 6x"},
                config.symmetryMode,
                idx -> { config.symmetryMode = idx; cb.onConfigChanged(); rebuildContent(); });

        addSectionTitle("Sound-Reactive (Microphone)");
        addSwitchRow("Enable Mic Audio Mode", config.audioEnabled, v -> cb.onAudioToggleRequested(v));
        addSlider("Mic Sensitivity", config.audioSensitivity, 0.2f, 3.0f, "%.2fx", 1f, v -> { config.audioSensitivity = v; cb.onConfigChanged(); });
        addSwitchRow("Beat Triggers Dye Bursts", config.audioAffectsDye, v -> { config.audioAffectsDye = v; cb.onConfigChanged(); });
        addSwitchRow("Bass Boosts Force", config.audioAffectsForce, v -> { config.audioAffectsForce = v; cb.onConfigChanged(); });
        addSwitchRow("Music Pulses Particles", config.audioAffectsParticles, v -> { config.audioAffectsParticles = v; cb.onConfigChanged(); });
        addSwitchRow("Music Pulses Bloom Glow", config.audioAffectsGlow, v -> { config.audioAffectsGlow = v; cb.onConfigChanged(); });

        addSectionTitle("App");
        addSwitchRow("Haptic Feedback", config.hapticsEnabled, v -> {
            config.hapticsEnabled = v;
            Haptics.enabled = v;
            if (v) Haptics.soft(this);
            cb.onConfigChanged();
        });
        addActionButton("Set as Live Wallpaper", 0xFFE8E4DA, 0xFF141518, v -> { Haptics.firm(v); cb.onLaunchLiveWallpaper(); });
        addActionButton("Reset Defaults", 0x1CEFECE4, 0xFFCFCBC2, v -> {
            Haptics.soft(v);
            cb.onResetDefaults();
            refresh();
        });
    }

    // ---- Reusable UI Builders ----
    private void addSectionTitle(String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text.toUpperCase(Locale.US));
        tv.setTextColor(0xFF9C9A93);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.2f);
        tv.setLetterSpacing(0.11f);
        LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        lp.bottomMargin = dp(6);
        contentContainer.addView(tv, lp);
    }

    private interface FloatListener { void onChange(float v); }
    private interface BoolListener { void onChange(boolean v); }
    private interface IntListener { void onChange(int v); }

    private void addSlider(String label, float value, float min, float max, String fmt, float dispScale, FloatListener l) {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(VERTICAL);
        LayoutParams blp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        blp.bottomMargin = dp(8);

        LinearLayout hdr = new LinearLayout(ctx);
        hdr.setOrientation(HORIZONTAL);
        TextView lbl = new TextView(ctx);
        lbl.setText(label);
        lbl.setTextColor(0xFFEAE7DF);
        lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        TextView valTv = new TextView(ctx);
        valTv.setText(String.format(Locale.US, fmt, value * dispScale));
        valTv.setTextColor(0xFFCFCBC2);
        valTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        hdr.addView(lbl, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        hdr.addView(valTv);
        box.addView(hdr);

        SeekBar sb = new SeekBar(ctx);
        sb.setMax(1000);
        int prog = Math.round(((value - min) / Math.max(0.0001f, max - min)) * 1000f);
        sb.setProgress(Math.max(0, Math.min(1000, prog)));
        sb.setProgressTintList(ColorStateList.valueOf(0xFFE8E4DA));
        sb.setThumbTintList(ColorStateList.valueOf(0xFFF3F0E8));
        sb.setProgressBackgroundTintList(ColorStateList.valueOf(0x28EFECE4));
        final int[] lastBucket = {prog / 80};
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int p, boolean fromUser) {
                if (!fromUser) return;
                int b = p / 80;
                if (b != lastBucket[0]) { lastBucket[0] = b; Haptics.tick(seekBar); }
                float nv = min + (max - min) * (p / 1000f);
                valTv.setText(String.format(Locale.US, fmt, nv * dispScale));
                l.onChange(nv);
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { Haptics.tick(seekBar); }
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        box.addView(sb, new LayoutParams(LayoutParams.MATCH_PARENT, dp(26)));
        contentContainer.addView(box, blp);
    }

    private void addSwitchRow(String label, boolean checked, BoolListener l) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LayoutParams rlp = new LayoutParams(LayoutParams.MATCH_PARENT, dp(38));
        rlp.bottomMargin = dp(4);
        TextView tv = new TextView(ctx);
        tv.setText(label);
        tv.setTextColor(0xFFEAE7DF);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        row.addView(tv, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        Switch sw = new Switch(ctx);
        sw.setChecked(checked);
        sw.setThumbTintList(ColorStateList.valueOf(checked ? 0xFFE8E4DA : 0xFF8E8C85));
        sw.setTrackTintList(ColorStateList.valueOf(checked ? 0x55E8E4DA : 0x26EFECE4));
        sw.setOnCheckedChangeListener((b, isChecked) -> {
            Haptics.soft(b);
            sw.setThumbTintList(ColorStateList.valueOf(isChecked ? 0xFFE8E4DA : 0xFF8E8C85));
            sw.setTrackTintList(ColorStateList.valueOf(isChecked ? 0x55E8E4DA : 0x26EFECE4));
            l.onChange(isChecked);
        });
        row.addView(sw);
        row.setOnClickListener(v -> sw.toggle());
        contentContainer.addView(row, rlp);
    }

    private void addColorRow(String label, int color, IntListener l) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(7), dp(10), dp(7));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x14EFECE4);
        bg.setCornerRadius(dp(12));
        row.setBackground(bg);
        LayoutParams rlp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        rlp.bottomMargin = dp(6);

        TextView tv = new TextView(ctx);
        tv.setText(label);
        tv.setTextColor(0xFFEAE7DF);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        row.addView(tv, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        TextView hex = new TextView(ctx);
        hex.setText(String.format("#%06X", color & 0xFFFFFF));
        hex.setTextColor(0xFF9C9A93);
        hex.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        hex.setPadding(0, 0, dp(8), 0);
        row.addView(hex);

        View sw = new View(ctx);
        GradientDrawable sd = new GradientDrawable();
        sd.setColor(color | 0xFF000000);
        sd.setCornerRadius(dp(7));
        sd.setStroke(dp(1), 0x40EFECE4);
        sw.setBackground(sd);
        row.addView(sw, new LayoutParams(dp(36), dp(24)));

        row.setOnClickListener(v -> { Haptics.soft(v); ColorPickerDialog.show(ctx, label, color, l::onChange); });
        contentContainer.addView(row, rlp);
    }

    private void addChipRow(String label, String[] options, int selected, IntListener l) {
        TextView tv = new TextView(ctx);
        tv.setText(label);
        tv.setTextColor(0xFFAEACA4);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        LayoutParams tlp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        tlp.bottomMargin = dp(4);
        tlp.topMargin = dp(2);
        contentContainer.addView(tv, tlp);

        HorizontalScrollView hsv = new HorizontalScrollView(ctx);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(HORIZONTAL);
        for (int i = 0; i < options.length; i++) {
            final int idx = i;
            TextView chip = new TextView(ctx);
            chip.setText(options[i]);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            boolean sel = (i == selected);
            chip.setTextColor(sel ? 0xFF141518 : 0xFFD4D1C8);
            chip.getPaint().setFakeBoldText(sel);
            chip.setPadding(dp(12), dp(6), dp(12), dp(6));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(sel ? 0xFFE8E4DA : 0x18EFECE4);
            bg.setCornerRadius(dp(14));
            chip.setBackground(bg);
            LayoutParams clp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
            if (i > 0) clp.leftMargin = dp(6);
            chip.setOnClickListener(v -> { Haptics.tick(v); l.onChange(idx); });
            row.addView(chip, clp);
        }
        hsv.addView(row);
        LayoutParams hlp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        hlp.bottomMargin = dp(8);
        contentContainer.addView(hsv, hlp);
    }

    private void addActionButton(String label, int bgColor, int fgColor, OnClickListener l) {
        Button b = makeSmallBtn(label, bgColor, fgColor, l);
        LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT, dp(40));
        lp.bottomMargin = dp(8);
        contentContainer.addView(b, lp);
    }

    private Button makeSmallBtn(String label, int bgColor, int fgColor, OnClickListener l) {
        Button b = new Button(ctx);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(fgColor);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(bgColor);
        gd.setCornerRadius(dp(12));
        b.setBackground(gd);
        b.setElevation(0f);
        b.setStateListAnimator(null);
        b.setOnClickListener(v -> { Haptics.soft(v); l.onClick(v); });
        b.setPadding(dp(8), 0, dp(8), 0);
        return b;
    }

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, ctx.getResources().getDisplayMetrics()));
    }
}
