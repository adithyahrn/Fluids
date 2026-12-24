package com.fluidmotion.app;

import android.content.Context;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.view.HapticFeedbackConstants;
import android.view.View;

public final class Haptics {
    public static volatile boolean enabled = true;
    private static Vibrator vibrator;

    private Haptics() {}

    public static void init(Context ctx) {
        if (ctx == null) return;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                VibratorManager vm = (VibratorManager) ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
                if (vm != null) vibrator = vm.getDefaultVibrator();
            } else {
                vibrator = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
            }
        } catch (Throwable ignored) {}
    }

    public static void tick(View v) {
        if (!enabled) return;
        if (v != null) {
            try {
                v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK,
                        HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
                return;
            } catch (Throwable ignored) {}
        }
        vibrateFallback(8, 55, VibrationEffect.EFFECT_TICK);
    }

    public static void soft(View v) {
        if (!enabled) return;
        if (v != null) {
            try {
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY,
                        HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
            } catch (Throwable ignored) {}
        }
        vibrateFallback(14, 90, VibrationEffect.EFFECT_CLICK);
    }

    public static void firm(View v) {
        if (!enabled) return;
        vibrateFallback(22, 150, VibrationEffect.EFFECT_HEAVY_CLICK);
    }

    public static void chime() {
        if (!enabled || vibrator == null) return;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createWaveform(
                        new long[]{0, 35, 110, 45}, new int[]{0, 110, 0, 80}, -1));
            }
        } catch (Throwable ignored) {}
    }

    @SuppressWarnings("deprecation")
    private static void vibrateFallback(long ms, int amp, int effectId) {
        Vibrator vib = vibrator;
        if (vib == null) return;
        try {
            if (!vib.hasVibrator()) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                vib.vibrate(VibrationEffect.createPredefined(effectId));
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vib.vibrate(VibrationEffect.createOneShot(ms, amp));
            } else {
                vib.vibrate(ms);
            }
        } catch (Throwable ignored) {}
    }
}
