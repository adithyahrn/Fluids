package com.fluidmotion.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Choreographer;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * Calm, balanced zen Home Screen with responsive non-overlapping river-stone
 * buttons, critically damped spring physics, soft wake sway, ripples, and haptics.
 */
public class HomeMenuView extends View implements Choreographer.FrameCallback {
    public interface Callbacks {
        void onOpenFluidStudio();
        void onOpenParticleLab();
        void onOpenTimerMode();
        void onOpenFunPresets();
        void onOpenLiveWallpaper();
        void onOpenQuickSettings();
        void onWaterTouch(float nx, float ny, float dx, float dy, boolean isDown);
    }

    private static class Stone {
        final String label;
        final String sub;
        final int action;
        final int row; // 0, 1, 2
        final int col; // 0=left, 1=right
        final boolean primary;
        final float phase;

        // Critically damped spring offsets (px)
        float ox, oy;
        float vx, vy;
        float scale = 1f, vScale = 0f;
        float rot = 0f, vRot = 0f;

        // Computed safe layout anchors
        float anchorX, anchorY;
        float cx, cy, w, h;
        boolean pressed = false;
        final RectF rect = new RectF();

        Stone(String label, String sub, int action, int row, int col, boolean primary, float phase) {
            this.label = label;
            this.sub = sub;
            this.action = action;
            this.row = row;
            this.col = col;
            this.primary = primary;
            this.phase = phase;
        }
    }

    private static class Ripple {
        float x, y, r, maxR, alpha;
        Ripple(float x, float y, float maxR) {
            this.x = x; this.y = y; this.r = 6f; this.maxR = maxR; this.alpha = 0.38f;
        }
    }

    private static final int ACT_FLUID = 0;
    private static final int ACT_PARTICLES = 1;
    private static final int ACT_TIMER = 2;
    private static final int ACT_THEMES = 3;
    private static final int ACT_WALLPAPER = 4;
    private static final int ACT_SETTINGS = 5;

    private final Callbacks cb;
    private final List<Stone> stones = new ArrayList<>();
    private final List<Ripple> ripples = new ArrayList<>();

    private final Paint titlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stoneFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stoneStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stoneText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stoneSub = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ripplePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private boolean running = false;
    private long lastNs = 0L;
    private float time = 0f;

    private float insetTop = 0f, insetBottom = 0f;
    private float tiltX = 0f, tiltY = 0f;
    private float smoothTiltX = 0f, smoothTiltY = 0f;
    private float titleOx = 0f, titleOy = 0f, titleVx = 0f, titleVy = 0f;
    private float titleAnchorY = 0f;

    private int activePid = -1;
    private Stone draggedStone = null;
    private float downX, downY, lastX, lastY;
    private boolean wakeActive = false;
    private float wakeX, wakeY;

    public HomeMenuView(Context ctx, Callbacks cb) {
        super(ctx);
        this.cb = cb;

        // Clean 3x2 balanced river-stone layout (never overlaps on any screen!)
        stones.add(new Stone("Fluid", "touch flow", ACT_FLUID, 0, 0, true, 0.0f));
        stones.add(new Stone("Particles", "drifting light", ACT_PARTICLES, 0, 1, true, 1.8f));
        stones.add(new Stone("Timer", "still focus", ACT_TIMER, 1, 0, false, 3.1f));
        stones.add(new Stone("Themes", "looks & play", ACT_THEMES, 1, 1, false, 4.4f));
        stones.add(new Stone("Wallpaper", null, ACT_WALLPAPER, 2, 0, false, 2.2f));
        stones.add(new Stone("Settings", null, ACT_SETTINGS, 2, 1, false, 5.1f));

        Typeface serif = Typeface.create(Typeface.SERIF, Typeface.NORMAL);
        titlePaint.setTypeface(serif);
        titlePaint.setColor(0xF2EFECE4);
        titlePaint.setTextAlign(Paint.Align.CENTER);
        titlePaint.setTextSize(sp(44));
        titlePaint.setLetterSpacing(0.08f);

        linePaint.setColor(0x3AEFECE4);
        linePaint.setStrokeWidth(dp(1));
        linePaint.setStrokeCap(Paint.Cap.ROUND);

        stoneFill.setStyle(Paint.Style.FILL);
        stoneStroke.setStyle(Paint.Style.STROKE);
        stoneStroke.setStrokeWidth(dp(0.9f));

        stoneText.setTypeface(serif);
        stoneText.setTextAlign(Paint.Align.CENTER);
        stoneText.setColor(0xEEF0EFEA);

        stoneSub.setTextAlign(Paint.Align.CENTER);
        stoneSub.setColor(0xA0C7C4BC);
        stoneSub.setTextSize(sp(10.5f));
        stoneSub.setLetterSpacing(0.03f);

        ripplePaint.setStyle(Paint.Style.STROKE);
        ripplePaint.setStrokeWidth(dp(1.1f));
    }

    public void setSafeInsets(int top, int bottom) {
        this.insetTop = top;
        this.insetBottom = bottom;
        computeLayout(getWidth(), getHeight());
    }

    public void setTilt(float tx, float ty) {
        this.tiltX = Math.max(-1f, Math.min(1f, tx));
        this.tiltY = Math.max(-1f, Math.min(1f, ty));
    }

    public void start() {
        if (running) return;
        running = true;
        lastNs = System.nanoTime();
        Choreographer.getInstance().postFrameCallback(this);
    }

    public void stop() {
        running = false;
        Choreographer.getInstance().removeFrameCallback(this);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        computeLayout(w, h);
    }

    private void computeLayout(float w, float h) {
        if (w <= 0 || h <= 0) return;
        float topSafe = Math.max(dp(24), insetTop + dp(12));
        float botSafe = Math.max(dp(24), insetBottom + dp(16));
        float availH = Math.max(dp(300), h - topSafe - botSafe);

        float sidePad = dp(24);
        float gapX = dp(14);
        float maxW = Math.min(dp(162), (w - sidePad * 2f - gapX) * 0.5f);
        float stoneW = Math.max(dp(110), maxW);

        float h0 = dp(68);
        float h1 = dp(60);
        float h2 = dp(46);
        float gapY = dp(16);

        float gridH = h0 + gapY + h1 + gapY + h2;
        float titleBlockH = dp(76);
        float totalBlockH = titleBlockH + dp(38) + gridH;

        float startY = topSafe + Math.max(dp(12), (availH - totalBlockH) * 0.44f);
        titleAnchorY = startY + dp(46);

        float gridTop = startY + titleBlockH + dp(38);
        float centerX = w * 0.5f;
        float leftX = centerX - gapX * 0.5f - stoneW * 0.5f;
        float rightX = centerX + gapX * 0.5f + stoneW * 0.5f;

        float row0Y = gridTop + h0 * 0.5f;
        float row1Y = gridTop + h0 + gapY + h1 * 0.5f;
        float row2Y = gridTop + h0 + gapY + h1 + gapY + h2 * 0.5f;

        for (Stone s : stones) {
            s.w = stoneW;
            s.h = (s.row == 0) ? h0 : (s.row == 1 ? h1 : h2);
            s.anchorX = (s.col == 0) ? leftX : rightX;
            s.anchorY = (s.row == 0) ? row0Y : (s.row == 1 ? row1Y : row2Y);
            if (s.cx == 0 && s.cy == 0) {
                s.cx = s.anchorX;
                s.cy = s.anchorY;
            }
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (getVisibility() == VISIBLE) start();
    }

    @Override
    protected void onDetachedFromWindow() {
        stop();
        super.onDetachedFromWindow();
    }

    @Override
    public void setVisibility(int visibility) {
        super.setVisibility(visibility);
        if (visibility == VISIBLE) start();
        else stop();
    }

    @Override
    public void doFrame(long frameTimeNanos) {
        if (!running) return;
        float dt = (frameTimeNanos - lastNs) / 1_000_000_000f;
        lastNs = frameTimeNanos;
        dt = Math.max(0.004f, Math.min(0.033f, dt));
        time += dt;

        stepPhysics(dt);
        invalidate();
        Choreographer.getInstance().postFrameCallback(this);
    }

    private void stepPhysics(float dt) {
        float w = Math.max(1f, getWidth());
        float h = Math.max(1f, getHeight());
        if (titleAnchorY <= 0f) computeLayout(w, h);

        smoothTiltX += (tiltX - smoothTiltX) * 0.08f;
        smoothTiltY += (tiltY - smoothTiltY) * 0.08f;

        // Critically damped title spring (gentle, rock-solid)
        float tTx = smoothTiltX * dp(6) + (float) Math.sin(time * 0.45f) * dp(2.0f);
        float tTy = smoothTiltY * dp(4) + (float) Math.cos(time * 0.38f) * dp(2.5f);
        titleVx += ((tTx - titleOx) * 42f - titleVx * 9.5f) * dt;
        titleVy += ((tTy - titleOy) * 42f - titleVy * 9.5f) * dt;
        titleOx += titleVx * dt;
        titleOy += titleVy * dt;

        float maxOff = dp(24);
        float kSpring = 64f;   // Natural frequency squared
        float kDamp = 12.5f;   // Near-critical damping (smooth settle, tiny gentle overshoot)

        for (Stone s : stones) {
            float bobX = (float) Math.sin(time * 0.60f + s.phase) * dp(2.5f);
            float bobY = (float) Math.cos(time * 0.52f + s.phase * 1.2f) * dp(3.5f);
            float parX = smoothTiltX * dp(s.primary ? 7f : 4.5f);
            float parY = smoothTiltY * dp(s.primary ? 5f : 3.5f);

            float targetX = bobX + parX;
            float targetY = bobY + parY;

            if (!s.pressed) {
                float ax = (targetX - s.ox) * kSpring - s.vx * kDamp;
                float ay = (targetY - s.oy) * kSpring - s.vy * kDamp;

                // Soft fluid wake push when finger glides across open water
                if (wakeActive) {
                    float dx = (s.anchorX + s.ox) - wakeX;
                    float dy = (s.anchorY + s.oy) - wakeY;
                    float dist = (float) Math.hypot(dx, dy);
                    float range = dp(130);
                    if (dist < range && dist > 1f) {
                        float strength = (1f - dist / range);
                        ax += (dx / dist) * strength * dp(460);
                        ay += (dy / dist) * strength * dp(460);
                    }
                }

                s.vx += ax * dt;
                s.vy += ay * dt;
                s.ox += s.vx * dt;
                s.oy += s.vy * dt;

                // Clamp smoothly inside safe bubble so buttons NEVER scatter off-screen!
                float od = (float) Math.hypot(s.ox, s.oy);
                if (od > maxOff) {
                    s.ox *= maxOff / od;
                    s.oy *= maxOff / od;
                    s.vx *= 0.6f;
                    s.vy *= 0.6f;
                }
            }

            // Smooth squish & rebound scale
            float sTarget = s.pressed ? 0.93f : 1.0f;
            s.vScale += ((sTarget - s.scale) * 260f - s.vScale * 22f) * dt;
            s.scale += s.vScale * dt;

            // Very subtle calm tilt (max +/- 3 deg)
            float rTarget = Math.max(-3.0f, Math.min(3.0f, s.vx * 0.012f));
            s.vRot += ((rTarget - s.rot) * 70f - s.vRot * 12f) * dt;
            s.rot += s.vRot * dt;

            s.cx = s.anchorX + s.ox;
            s.cy = s.anchorY + s.oy;
        }

        // Update ripple rings
        for (int i = ripples.size() - 1; i >= 0; i--) {
            Ripple rp = ripples.get(i);
            rp.r += (rp.maxR - rp.r) * dt * 3.8f + dp(20) * dt;
            rp.alpha *= (float) Math.pow(0.14, dt);
            if (rp.alpha < 0.015f || rp.r > rp.maxR) ripples.remove(i);
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;

        // Delicate water ripples
        for (Ripple rp : ripples) {
            ripplePaint.setColor(Color.argb(Math.round(rp.alpha * 255), 239, 236, 228));
            c.drawCircle(rp.x, rp.y, rp.r, ripplePaint);
        }

        // Subtle breathing ambient halo behind the wordmark
        float tx = w * 0.5f + titleOx;
        float ty = titleAnchorY + titleOy;
        float haloPulse = 0.5f + 0.5f * (float) Math.sin(time * 0.85f);
        float haloR = dp(128) + dp(12) * haloPulse;
        haloPaint.setShader(new android.graphics.RadialGradient(
                tx, ty - dp(10), haloR,
                new int[]{Color.argb(Math.round((16 + 10 * haloPulse)), 239, 236, 228), 0x00EFECE4},
                new float[]{0.0f, 1.0f},
                android.graphics.Shader.TileMode.CLAMP));
        c.drawCircle(tx, ty - dp(10), haloR, haloPaint);

        // Centered serif wordmark
        c.drawText("Fluidia", tx, ty, titlePaint);
        float lineY = ty + dp(18);
        c.drawLine(tx - dp(20), lineY, tx + dp(20), lineY, linePaint);

        // Floating river-stone menu items
        for (Stone s : stones) {
            c.save();
            c.translate(s.cx, s.cy);
            c.rotate(s.rot);
            c.scale(s.scale, s.scale);

            float hw = s.w * 0.5f;
            float hh = s.h * 0.5f;
            float rad = hh;
            s.rect.set(-hw, -hh, hw, hh);

            if (s.pressed) {
                stoneFill.setColor(0x36EFECE4);
                stoneStroke.setColor(0x70EFECE4);
            } else if (s.primary) {
                stoneFill.setColor(0x280E1015);
                stoneStroke.setColor(0x42EFECE4);
            } else {
                stoneFill.setColor(0x1E0E1015);
                stoneStroke.setColor(0x2AEFECE4);
            }
            c.drawRoundRect(s.rect, rad, rad, stoneFill);
            c.drawRoundRect(s.rect, rad, rad, stoneStroke);

            // Whisper-soft top rim highlight like smooth frosted glass
            linePaint.setColor(s.pressed ? 0x55EFECE4 : (s.primary ? 0x2AEFECE4 : 0x1AEFECE4));
            c.drawLine(-hw * 0.42f, -hh + dp(1.2f), hw * 0.42f, -hh + dp(1.2f), linePaint);
            linePaint.setColor(0x3AEFECE4);

            stoneText.setTextSize(sp(s.primary ? 17.5f : (s.sub != null ? 15f : 13f)));
            stoneText.setColor(s.primary ? 0xF4F2EFE8 : 0xE2EAE7DF);
            Paint.FontMetrics fm = stoneText.getFontMetrics();
            if (s.sub != null) {
                float textY = -dp(5) - (fm.ascent + fm.descent) * 0.5f;
                c.drawText(s.label, 0, textY, stoneText);
                c.drawText(s.sub, 0, textY + dp(16), stoneSub);
            } else {
                float textY = -(fm.ascent + fm.descent) * 0.5f;
                c.drawText(s.label, 0, textY, stoneText);
            }
            c.restore();
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float w = Math.max(1f, getWidth());
        float h = Math.max(1f, getHeight());
        float x = e.getX();
        float y = e.getY();

        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                activePid = e.getPointerId(0);
                downX = lastX = x;
                downY = lastY = y;
                draggedStone = hitTestStone(x, y);
                ripples.add(new Ripple(x, y, dp(draggedStone != null ? 86 : 70)));
                if (draggedStone != null) {
                    draggedStone.pressed = true;
                    draggedStone.vx = 0f;
                    draggedStone.vy = 0f;
                    Haptics.soft(this);
                } else {
                    wakeActive = true;
                    wakeX = x; wakeY = y;
                    Haptics.tick(this);
                }
                cb.onWaterTouch(x / w, 1f - y / h, 0f, 0f, true);
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (e.getPointerId(0) != activePid) return true;
                float dx = x - lastX;
                float dy = y - lastY;
                if (draggedStone != null) {
                    float pullX = (x - downX) * 0.45f;
                    float pullY = (y - downY) * 0.45f;
                    float maxPull = dp(24);
                    float pd = (float) Math.hypot(pullX, pullY);
                    if (pd > maxPull) {
                        pullX *= maxPull / pd;
                        pullY *= maxPull / pd;
                    }
                    draggedStone.ox = pullX;
                    draggedStone.oy = pullY;
                    draggedStone.vx = dx * 1.6f;
                    draggedStone.vy = dy * 1.6f;
                } else {
                    wakeActive = true;
                    wakeX = x; wakeY = y;
                    if (Math.hypot(dx, dy) > dp(24) && ripples.size() < 8) {
                        ripples.add(new Ripple(x, y, dp(48)));
                    }
                }
                cb.onWaterTouch(x / w, 1f - y / h, dx / w, -dy / h, false);
                lastX = x; lastY = y;
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                float totalDist = (float) Math.hypot(x - downX, y - downY);
                if (draggedStone != null) {
                    Stone s = draggedStone;
                    s.pressed = false;
                    s.vScale += 2.6f;
                    draggedStone = null;
                    if (e.getActionMasked() == MotionEvent.ACTION_UP && totalDist < dp(24)) {
                        Haptics.firm(this);
                        dispatch(s.action);
                    } else {
                        Haptics.tick(this);
                    }
                }
                wakeActive = false;
                activePid = -1;
                return true;
            }
        }
        return super.onTouchEvent(e);
    }

    private Stone hitTestStone(float x, float y) {
        for (int i = stones.size() - 1; i >= 0; i--) {
            Stone s = stones.get(i);
            if (Math.abs(x - s.cx) <= s.w * 0.54f && Math.abs(y - s.cy) <= s.h * 0.58f) {
                return s;
            }
        }
        return null;
    }

    private void dispatch(int action) {
        switch (action) {
            case ACT_FLUID: cb.onOpenFluidStudio(); break;
            case ACT_PARTICLES: cb.onOpenParticleLab(); break;
            case ACT_TIMER: cb.onOpenTimerMode(); break;
            case ACT_THEMES: cb.onOpenFunPresets(); break;
            case ACT_WALLPAPER: cb.onOpenLiveWallpaper(); break;
            case ACT_SETTINGS: cb.onOpenQuickSettings(); break;
        }
    }

    private float dp(float v) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private float sp(float v) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, getResources().getDisplayMetrics());
    }
}
