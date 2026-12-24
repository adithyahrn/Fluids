package com.fluidmotion.app;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.text.InputFilter;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

public class ColorPickerDialog {
    public interface OnColorSelected {
        void onSelected(int color);
    }

    private static final int[] QUICK_SWATCHES = {
            0xFF000000, 0xFF07080F, 0xFF141824, 0xFFF5F1E8, 0xFFFFFFFF,
            0xFF00F0FF, 0xFF38BDF8, 0xFF2563EB, 0xFF6366F1, 0xFFA855F7,
            0xFFFF2E93, 0xFFFF1744, 0xFFFF6D00, 0xFFFFD600, 0xFF00E676,
            0xFF14B8A6, 0xFF84CC16, 0xFFD97706, 0xFFEC4899, 0xFF94A3B8
    };

    public static void show(Context ctx, String title, int initialColor, OnColorSelected callback) {
        final float[] hsv = new float[3];
        Color.colorToHSV(initialColor | 0xFF000000, hsv);
        final int[] current = {initialColor | 0xFF000000};

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(ctx, 18);
        root.setPadding(pad, pad, pad, pad);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xF20E0F13);
        bg.setCornerRadius(dp(ctx, 20));
        bg.setStroke(dp(ctx, 1), 0x24EFECE4);
        root.setBackground(bg);

        // Header + preview swatch
        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvTitle = new TextView(ctx);
        tvTitle.setText(title);
        tvTitle.setTextColor(0xFFEFECE4);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        tvTitle.getPaint().setFakeBoldText(true);
        header.addView(tvTitle, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        final View preview = new View(ctx);
        final GradientDrawable prevBg = new GradientDrawable();
        prevBg.setColor(current[0]);
        prevBg.setCornerRadius(dp(ctx, 8));
        prevBg.setStroke(dp(ctx, 1), 0x40EFECE4);
        preview.setBackground(prevBg);
        header.addView(preview, new LinearLayout.LayoutParams(dp(ctx, 44), dp(ctx, 26)));
        root.addView(header);

        // SV Box
        final SVBox svBox = new SVBox(ctx, hsv);
        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(ctx, 180));
        svLp.topMargin = dp(ctx, 14);
        root.addView(svBox, svLp);

        // Hue Bar
        final HueBar hueBar = new HueBar(ctx, hsv);
        LinearLayout.LayoutParams hbLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(ctx, 28));
        hbLp.topMargin = dp(ctx, 12);
        root.addView(hueBar, hbLp);

        // Hex input row
        LinearLayout hexRow = new LinearLayout(ctx);
        hexRow.setOrientation(LinearLayout.HORIZONTAL);
        hexRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams hrLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        hrLp.topMargin = dp(ctx, 12);
        root.addView(hexRow, hrLp);

        TextView hexLbl = new TextView(ctx);
        hexLbl.setText("HEX #");
        hexLbl.setTextColor(0xFF9C9A93);
        hexLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        hexRow.addView(hexLbl);

        final EditText hexInput = new EditText(ctx);
        hexInput.setTextColor(0xFFEFECE4);
        hexInput.setHintTextColor(0xFF8E8C85);
        hexInput.setInputType(InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        hexInput.setFilters(new InputFilter[]{new InputFilter.LengthFilter(6)});
        hexInput.setText(String.format("%06X", current[0] & 0xFFFFFF));
        hexInput.setSingleLine(true);
        hexInput.setBackgroundColor(0x18EFECE4);
        hexInput.setPadding(dp(ctx, 10), dp(ctx, 6), dp(ctx, 10), dp(ctx, 6));
        LinearLayout.LayoutParams hiLp = new LinearLayout.LayoutParams(dp(ctx, 100), LinearLayout.LayoutParams.WRAP_CONTENT);
        hiLp.leftMargin = dp(ctx, 6);
        hexRow.addView(hexInput, hiLp);

        Button applyHex = new Button(ctx);
        applyHex.setText("Apply");
        applyHex.setAllCaps(false);
        applyHex.setTextColor(0xFF141518);
        GradientDrawable ahBg = new GradientDrawable();
        ahBg.setColor(0xFFE8E4DA);
        ahBg.setCornerRadius(dp(ctx, 8));
        applyHex.setBackground(ahBg);
        LinearLayout.LayoutParams ahLp = new LinearLayout.LayoutParams(dp(ctx, 72), dp(ctx, 32));
        ahLp.leftMargin = dp(ctx, 10);
        hexRow.addView(applyHex, ahLp);

        final Runnable refreshUi = () -> {
            current[0] = Color.HSVToColor(hsv);
            prevBg.setColor(current[0]);
            preview.invalidate();
            svBox.invalidate();
            hueBar.invalidate();
            String h = String.format("%06X", current[0] & 0xFFFFFF);
            if (!hexInput.hasFocus()) {
                hexInput.setText(h);
            }
        };

        svBox.listener = (s, v) -> {
            hsv[1] = s;
            hsv[2] = v;
            hexInput.clearFocus();
            refreshUi.run();
        };
        hueBar.listener = h -> {
            hsv[0] = h;
            hexInput.clearFocus();
            refreshUi.run();
        };
        applyHex.setOnClickListener(v -> {
            String raw = hexInput.getText().toString().trim();
            try {
                int parsed = Color.parseColor("#" + raw);
                Color.colorToHSV(parsed | 0xFF000000, hsv);
                hexInput.clearFocus();
                refreshUi.run();
            } catch (Exception ignored) {}
        });

        // Quick swatches (2 rows of 10)
        for (int row = 0; row < 2; row++) {
            LinearLayout swRow = new LinearLayout(ctx);
            swRow.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams srLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(ctx, 26));
            srLp.topMargin = dp(ctx, row == 0 ? 12 : 6);
            for (int col = 0; col < 10; col++) {
                final int sc = QUICK_SWATCHES[row * 10 + col];
                View sw = new View(ctx);
                GradientDrawable sd = new GradientDrawable();
                sd.setColor(sc);
                sd.setCornerRadius(dp(ctx, 6));
                sd.setStroke(dp(ctx, 1), 0x24EFECE4);
                sw.setBackground(sd);
                LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
                if (col > 0) slp.leftMargin = dp(ctx, 4);
                sw.setOnClickListener(v -> {
                    Color.colorToHSV(sc, hsv);
                    hexInput.clearFocus();
                    refreshUi.run();
                });
                swRow.addView(sw, slp);
            }
            root.addView(swRow, srLp);
        }

        // Action buttons
        LinearLayout btns = new LinearLayout(ctx);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        btns.setGravity(Gravity.END);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        bLp.topMargin = dp(ctx, 16);

        AlertDialog dialog = new AlertDialog.Builder(ctx, android.R.style.Theme_Material_Dialog_Alert)
                .setView(root)
                .create();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        }

        Button cancel = new Button(ctx);
        cancel.setText("Cancel");
        cancel.setAllCaps(false);
        cancel.setTextColor(0xFF9C9A93);
        cancel.setBackgroundColor(Color.TRANSPARENT);
        cancel.setOnClickListener(v -> dialog.dismiss());
        btns.addView(cancel);

        Button ok = new Button(ctx);
        ok.setText("Choose Color");
        ok.setAllCaps(false);
        ok.setTextColor(0xFF060913);
        GradientDrawable okBg = new GradientDrawable();
        okBg.setColor(0xFFE8E4DA);
        okBg.setCornerRadius(dp(ctx, 10));
        ok.setBackground(okBg);
        ok.setPadding(dp(ctx, 16), 0, dp(ctx, 16), 0);
        LinearLayout.LayoutParams okLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(ctx, 38));
        okLp.leftMargin = dp(ctx, 8);
        ok.setOnClickListener(v -> {
            callback.onSelected(current[0]);
            dialog.dismiss();
        });
        btns.addView(ok, okLp);
        root.addView(btns, bLp);

        dialog.show();
    }

    private static class SVBox extends View {
        interface Listener { void onChanged(float s, float v); }
        final float[] hsv;
        Listener listener;
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF rect = new RectF();

        SVBox(Context ctx, float[] hsv) {
            super(ctx);
            this.hsv = hsv;
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(dp(ctx, 2.5f));
            ring.setColor(Color.WHITE);
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            rect.set(0, 0, w, h);
            float r = dp(getContext(), 12);
            int hueColor = Color.HSVToColor(new float[]{hsv[0], 1f, 1f});
            paint.setShader(new LinearGradient(0, 0, w, 0, Color.WHITE, hueColor, Shader.TileMode.CLAMP));
            c.drawRoundRect(rect, r, r, paint);
            paint.setShader(new LinearGradient(0, 0, 0, h, Color.TRANSPARENT, Color.BLACK, Shader.TileMode.CLAMP));
            c.drawRoundRect(rect, r, r, paint);
            paint.setShader(null);
            float cx = hsv[1] * w;
            float cy = (1f - hsv[2]) * h;
            c.drawCircle(cx, cy, dp(getContext(), 8), ring);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            getParent().requestDisallowInterceptTouchEvent(true);
            float s = Math.max(0f, Math.min(1f, e.getX() / Math.max(1, getWidth())));
            float v = 1f - Math.max(0f, Math.min(1f, e.getY() / Math.max(1, getHeight())));
            if (listener != null) listener.onChanged(s, v);
            return true;
        }
    }

    private static class HueBar extends View {
        interface Listener { void onChanged(float h); }
        final float[] hsv;
        Listener listener;
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint thumb = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF rect = new RectF();
        final int[] spectrum = {0xFFFF0000, 0xFFFFFF00, 0xFF00FF00, 0xFF00FFFF, 0xFF0000FF, 0xFFFF00FF, 0xFFFF0000};

        HueBar(Context ctx, float[] hsv) {
            super(ctx);
            this.hsv = hsv;
            thumb.setStyle(Paint.Style.STROKE);
            thumb.setStrokeWidth(dp(ctx, 3));
            thumb.setColor(Color.WHITE);
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            rect.set(0, 0, w, h);
            float r = h * 0.5f;
            paint.setShader(new LinearGradient(0, 0, w, 0, spectrum, null, Shader.TileMode.CLAMP));
            c.drawRoundRect(rect, r, r, paint);
            paint.setShader(null);
            float cx = Math.max(r, Math.min(w - r, (hsv[0] / 360f) * w));
            c.drawCircle(cx, h * 0.5f, h * 0.46f, thumb);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            getParent().requestDisallowInterceptTouchEvent(true);
            float h = Math.max(0f, Math.min(359.9f, (e.getX() / Math.max(1, getWidth())) * 360f));
            if (listener != null) listener.onChanged(h);
            return true;
        }
    }

    private static int dp(Context ctx, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, ctx.getResources().getDisplayMetrics()));
    }
}
