package com.fluidmotion.app;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.opengl.GLES30;
import android.opengl.GLSurfaceView;
import android.opengl.GLUtils;
import android.util.Log;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ConcurrentLinkedQueue;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

public class FluidRenderer implements GLSurfaceView.Renderer {
    private static final String TAG = "FluidiaGL";
    private static final int MAX_FIELDS = 16;
    private static final int MAX_UNDO = 6;
    private static final int MAX_GL_ERR_LOGS = 40;

    public interface ScreenshotCallback {
        void onCaptured(Bitmap bitmap);
    }

    public interface FpsListener {
        void onFps(int fps);
    }

    private static class FBO {
        int tex;
        int fbo;
        int width;
        int height;
        float texelX;
        float texelY;
    }

    private static class DoubleFBO {
        FBO read;
        FBO write;
        void swap() {
            FBO t = read;
            read = write;
            write = t;
        }
    }

    private static class SplatCmd {
        float x, y;
        float dx, dy;
        float r, g, b;
        float radius;
        int mode; // 0=normal splat, 1=radial attract/repel, 2=vortex
        float strength;
        boolean dyeOnly;
        boolean velOnly;
    }

    private static class SpawnCmd {
        float x, y;
        float dx, dy;
        int amount;
        float spread;
        float speed;
    }

    private volatile FluidConfig config;
    private volatile FluidConfig ambientOverride = null; // Used for calm Home / Timer screens
    private final Object fieldsLock = new Object();
    private final List<FieldObject> fields = new ArrayList<>();
    private volatile int selectedFieldId = -1;

    // Pending actions
    private final ConcurrentLinkedQueue<SplatCmd> splatQueue = new ConcurrentLinkedQueue<>();
    private final ConcurrentLinkedQueue<SpawnCmd> spawnQueue = new ConcurrentLinkedQueue<>();
    private volatile boolean pendingClearFluid = false;
    private volatile boolean pendingRebuildSim = false;
    private volatile boolean pendingResetParticles = false;
    private volatile ScreenshotCallback screenshotCallback = null;
    private FpsListener fpsListener;

    // Obstacle bitmap backing store + Undo stack
    private final Object obsLock = new Object();
    private Bitmap obstacleBitmap;
    private Canvas obstacleCanvas;
    private final Deque<Bitmap> undoStack = new ArrayDeque<>();
    private int obstacleTex = 0;
    private volatile boolean obstacleDirty = false;
    private final Paint wallPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wallFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint erasePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    // Viewport & simulation sizes
    private int viewW = 1;
    private int viewH = 1;
    private float aspect = 1f;
    private int currentSimGrid = -1;
    private boolean initialized = false;

    private static final int MAX_PARTICLES = ParticleEngine.MAX_PARTICLES;

    // Programs
    private int progCopy, progSplat, progForces, progEmitterDye;
    private int progCurl, progVorticity, progDivergence, progPressure, progGradSub, progAdvection;
    private int progBloomPre, progBloomBlur, progDisplay;
    private int progParticleDraw, progFieldOverlay;
    private int quadVao, quadVbo, partVao, partVbo;

    // Framebuffers
    private DoubleFBO velocity, dye, pressure;
    private FBO divergence, curl, bloomA, bloomB;
    private boolean hasFloatRender = false;
    private boolean hasColorBufferFloatExt = false;
    private boolean hasColorBufferHalfFloatExt = false;
    private boolean fluidFbosReady = false;
    private int glErrCount = 0;
    private int simInternalFmt = GLES30.GL_RGBA16F;
    private int simType = GLES30.GL_HALF_FLOAT;

    // Universal dual-mode Particle Engine (works WITH and WITHOUT fluid on all GPUs!)
    private final ParticleEngine particleEngine = new ParticleEngine();
    private final float[] pVerts = new float[MAX_PARTICLES * 8]; // x, y, vx, vy, r, g, b, seed
    private final float[] flowColorTmp = new float[4];
    private FloatBuffer pBuf;

    // Pre-allocated uniform arrays
    private final float[] fieldPosArr = new float[MAX_FIELDS * 4];
    private final float[] fieldParamArr = new float[MAX_FIELDS * 4];
    private final float[] fieldColorArr = new float[MAX_FIELDS * 4];
    private final float[] emitPosArr = new float[MAX_FIELDS * 4];
    private final float[] emitColArr = new float[MAX_FIELDS * 4];

    // Timing & dynamic inputs
    private long lastFrameNs = 0L;
    private float simTime = 0f;
    private float rainTimer = 0f;
    private int frameCount = 0;
    private long fpsTimerNs = 0L;
    private float colorPhase = 0f;
    private final Random rng = new Random();

    // Tilt / audio inputs
    private volatile float tiltX = 0f;
    private volatile float tiltY = 0f;
    private volatile float audioBass = 0f;
    private volatile float audioMid = 0f;
    private volatile float audioTreble = 0f;
    private volatile float audioEnergy = 0f;
    private volatile boolean audioBeat = false;

    public FluidRenderer(FluidConfig initialConfig) {
        this.config = initialConfig.copy();
        wallPaint.setColor(Color.WHITE);
        wallPaint.setStyle(Paint.Style.STROKE);
        wallPaint.setStrokeCap(Paint.Cap.ROUND);
        wallPaint.setStrokeJoin(Paint.Join.ROUND);

        wallFillPaint.setColor(Color.WHITE);
        wallFillPaint.setStyle(Paint.Style.FILL);

        erasePaint.setColor(Color.BLACK);
        erasePaint.setStyle(Paint.Style.STROKE);
        erasePaint.setStrokeCap(Paint.Cap.ROUND);
        erasePaint.setStrokeJoin(Paint.Join.ROUND);
    }

    public void setFpsListener(FpsListener l) {
        this.fpsListener = l;
    }

    public void setConfig(FluidConfig cfg) {
        int oldGrid = this.config.getGridSize();
        boolean oldResChanged = oldGrid != cfg.getGridSize();
        this.config = cfg.copy();
        if (oldResChanged) {
            pendingRebuildSim = true;
        }
    }

    public void setAmbientOverride(FluidConfig override) {
        this.ambientOverride = override != null ? override.copy() : null;
    }

    private FluidConfig activeCfg() {
        FluidConfig ov = ambientOverride;
        return ov != null ? ov : config;
    }

    public FluidConfig getConfig() {
        return config;
    }

    public void setFields(List<FieldObject> list) {
        synchronized (fieldsLock) {
            fields.clear();
            if (list != null) {
                for (FieldObject f : list) {
                    if (fields.size() >= MAX_FIELDS) break;
                    fields.add(f.copy());
                }
            }
        }
    }

    public void setSelectedFieldId(int id) {
        this.selectedFieldId = id;
    }

    public void setParticleTouch(int pointerId, float nx, float ny, float dx, float dy, int mode, float strength) {
        particleEngine.setTouch(pointerId, nx, ny, dx, dy, mode, strength);
    }

    public void setParticleTouch(float nx, float ny, int mode, float strength) {
        particleEngine.setTouch(0, nx, ny, 0f, 0f, mode, strength);
    }

    public void clearParticleTouch(int pointerId) {
        particleEngine.clearTouch(pointerId);
    }

    public void clearParticleTouch() {
        particleEngine.clearAllTouches();
    }

    public void setTiltGravity(float gx, float gy) {
        this.tiltX = gx;
        this.tiltY = gy;
    }

    public void setAudioLevels(float bass, float mid, float treble, float energy, boolean beat) {
        this.audioBass = bass;
        this.audioMid = mid;
        this.audioTreble = treble;
        this.audioEnergy = energy;
        if (beat) this.audioBeat = true;
    }

    public void queueParticleSpawn(float nx, float ny, float dx, float dy,
                                   int amount, float spreadWorld, float speedScale) {
        if (spawnQueue.size() > 64) return;
        SpawnCmd cmd = new SpawnCmd();
        cmd.x = nx; cmd.y = ny;
        cmd.dx = dx; cmd.dy = dy;
        cmd.amount = amount;
        cmd.spread = spreadWorld;
        cmd.speed = speedScale;
        spawnQueue.offer(cmd);
    }

    public void queueSplat(float nx, float ny, float dx, float dy, float r, float g, float b,
                           float radius, int mode, float strength, boolean dyeOnly, boolean velOnly) {
        if (splatQueue.size() > 96) return;
        SplatCmd cmd = new SplatCmd();
        cmd.x = nx; cmd.y = ny;
        cmd.dx = dx; cmd.dy = dy;
        cmd.r = r; cmd.g = g; cmd.b = b;
        cmd.radius = radius;
        cmd.mode = mode;
        cmd.strength = strength;
        cmd.dyeOnly = dyeOnly;
        cmd.velOnly = velOnly;
        splatQueue.offer(cmd);
    }

    public void triggerFirework(float nx, float ny) {
        FluidConfig cfg = activeCfg();
        int rays = 10;
        float baseHue = rng.nextFloat();
        float[] burstRgb = pickFluidColor(baseHue, 0.9f);
        for (int i = 0; i < rays; i++) {
            float a = (float) (i * Math.PI * 2.0 / rays) + (rng.nextFloat() - 0.5f) * 0.25f;
            float spd = (320f + rng.nextFloat() * 380f) * (cfg.forceStrength / 6.0f);
            float[] rgb = pickFluidColor((baseHue + i * 0.08f) % 1f, 0.9f);
            float dMul = cfg.dyeIntensity * 0.55f;
            queueSplat(nx + (float) Math.cos(a) * 0.015f, ny + (float) Math.sin(a) * 0.015f,
                    (float) Math.cos(a) * spd, (float) Math.sin(a) * spd,
                    rgb[0] * dMul, rgb[1] * dMul, rgb[2] * dMul,
                    cfg.brushRadius * 1.15f, 0, 0f, false, false);
        }
        // Spawn fresh sparks right at the firework center + outward radial impulse!
        float pSpeed = 0.85f + Math.min(1.1f, cfg.particleTouchForce * 0.08f);
        queueParticleSpawn(nx, ny, 0f, 0f, 32, 0.035f, pSpeed * 0.68f);
        particleEngine.applyRadialImpulse(nx, ny, 0.42f, pSpeed, burstRgb[0], burstRgb[1], burstRgb[2], cfg.symmetryMode);
    }

    public void triggerBurst(float count) {
        FluidConfig cfg = activeCfg();
        int n = Math.max(1, (int) count);
        for (int i = 0; i < n; i++) {
            float x = 0.16f + rng.nextFloat() * 0.68f;
            float y = 0.16f + rng.nextFloat() * 0.68f;
            float ang = rng.nextFloat() * (float) (Math.PI * 2.0);
            float spd = (250f + rng.nextFloat() * 480f) * (cfg.forceStrength / 6.0f);
            float[] rgb = pickFluidColor(rng.nextFloat(), spd / 800f);
            queueSplat(x, y,
                    (float) Math.cos(ang) * spd, (float) Math.sin(ang) * spd,
                    rgb[0] * cfg.dyeIntensity * 0.68f,
                    rgb[1] * cfg.dyeIntensity * 0.68f,
                    rgb[2] * cfg.dyeIntensity * 0.68f,
                    cfg.brushRadius * (1.0f + rng.nextFloat() * 0.5f),
                    0, 0f, false, false);
            queueParticleSpawn(x, y, 0f, 0f, 18, 0.04f, 0.42f + rng.nextFloat() * 0.35f);
            particleEngine.applyRadialImpulse(x, y, 0.34f, 0.55f + rng.nextFloat() * 0.5f,
                    rgb[0], rgb[1], rgb[2], cfg.symmetryMode);
        }
    }

    public void clearFluid() {
        pendingClearFluid = true;
    }

    public void resetFrameTimer() {
        lastFrameNs = System.nanoTime();
    }

    public void resetParticles() {
        pendingResetParticles = true;
    }

    public void requestScreenshot(ScreenshotCallback cb) {
        this.screenshotCallback = cb;
    }

    // ---- Obstacle Drawing, Shapes, Undo & Custom Text Walls ----
    private void ensureObstacleBitmap(int w, int h) {
        synchronized (obsLock) {
            int maxDim = 512;
            int bw, bh;
            if (w >= h) {
                bw = maxDim;
                bh = Math.max(128, Math.round(maxDim * (h / (float) Math.max(1, w))));
            } else {
                bh = maxDim;
                bw = Math.max(128, Math.round(maxDim * (w / (float) Math.max(1, h))));
            }
            if (obstacleBitmap == null || obstacleBitmap.getWidth() != bw || obstacleBitmap.getHeight() != bh) {
                Bitmap newBmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
                newBmp.eraseColor(Color.BLACK);
                if (obstacleBitmap != null) {
                    Canvas c = new Canvas(newBmp);
                    c.drawBitmap(obstacleBitmap, null, new android.graphics.Rect(0, 0, bw, bh), null);
                    obstacleBitmap.recycle();
                }
                undoStack.clear();
                obstacleBitmap = newBmp;
                obstacleCanvas = new Canvas(obstacleBitmap);
                obstacleDirty = true;
            }
        }
    }

    public void pushWallUndo() {
        synchronized (obsLock) {
            if (obstacleBitmap == null) return;
            Bitmap snap = obstacleBitmap.copy(Bitmap.Config.ARGB_8888, false);
            undoStack.push(snap);
            while (undoStack.size() > MAX_UNDO) {
                Bitmap old = undoStack.removeLast();
                old.recycle();
            }
        }
    }

    public boolean undoWall() {
        synchronized (obsLock) {
            if (undoStack.isEmpty() || obstacleBitmap == null || obstacleCanvas == null) return false;
            Bitmap prev = undoStack.pop();
            obstacleCanvas.drawColor(Color.BLACK);
            obstacleCanvas.drawBitmap(prev, 0, 0, null);
            prev.recycle();
            obstacleDirty = true;
            return true;
        }
    }

    public void drawWallStroke(float x0, float y0, float x1, float y1, float normWidth) {
        synchronized (obsLock) {
            if (obstacleBitmap == null || obstacleCanvas == null) return;
            float bw = obstacleBitmap.getWidth();
            float bh = obstacleBitmap.getHeight();
            wallPaint.setStrokeWidth(Math.max(5f, normWidth * Math.min(bw, bh)));
            obstacleCanvas.drawLine(x0 * bw, (1f - y0) * bh, x1 * bw, (1f - y1) * bh, wallPaint);
            obstacleDirty = true;
        }
    }

    public void drawWallCircle(float cx, float cy, float normRadius) {
        synchronized (obsLock) {
            if (obstacleBitmap == null || obstacleCanvas == null) return;
            float bw = obstacleBitmap.getWidth();
            float bh = obstacleBitmap.getHeight();
            float r = Math.max(10f, normRadius * Math.min(bw, bh));
            obstacleCanvas.drawCircle(cx * bw, (1f - cy) * bh, r, wallFillPaint);
            obstacleDirty = true;
        }
    }

    public void drawWallRect(float x0, float y0, float x1, float y1) {
        synchronized (obsLock) {
            if (obstacleBitmap == null || obstacleCanvas == null) return;
            float bw = obstacleBitmap.getWidth();
            float bh = obstacleBitmap.getHeight();
            float l = Math.min(x0, x1) * bw;
            float r = Math.max(x0, x1) * bw;
            float t = (1f - Math.max(y0, y1)) * bh;
            float b = (1f - Math.min(y0, y1)) * bh;
            if (r - l < 10f) { l -= 12f; r += 12f; }
            if (b - t < 10f) { t -= 12f; b += 12f; }
            obstacleCanvas.drawRoundRect(new RectF(l, t, r, b), 10f, 10f, wallFillPaint);
            obstacleDirty = true;
        }
    }

    public void eraseWallStroke(float x0, float y0, float x1, float y1, float normWidth) {
        synchronized (obsLock) {
            if (obstacleBitmap == null || obstacleCanvas == null) return;
            float bw = obstacleBitmap.getWidth();
            float bh = obstacleBitmap.getHeight();
            erasePaint.setStrokeWidth(Math.max(10f, normWidth * Math.min(bw, bh) * 1.4f));
            obstacleCanvas.drawLine(x0 * bw, (1f - y0) * bh, x1 * bw, (1f - y1) * bh, erasePaint);
            obstacleDirty = true;
        }
    }

    public void stampTextWall(String text, float normSize) {
        if (text == null || text.trim().isEmpty()) return;
        pushWallUndo();
        synchronized (obsLock) {
            if (obstacleBitmap == null || obstacleCanvas == null) return;
            float bw = obstacleBitmap.getWidth();
            float bh = obstacleBitmap.getHeight();
            Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
            tp.setColor(Color.WHITE);
            tp.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
            tp.setTextAlign(Paint.Align.CENTER);
            String trimmed = text.trim();
            float targetSize = Math.max(28f, bw * normSize * 0.24f);
            tp.setTextSize(targetSize);
            float measured = tp.measureText(trimmed);
            if (measured > bw * 0.88f) {
                targetSize *= (bw * 0.88f) / measured;
                tp.setTextSize(targetSize);
            }
            Paint.FontMetrics fm = tp.getFontMetrics();
            float cy = bh * 0.52f - (fm.ascent + fm.descent) * 0.5f;
            obstacleCanvas.drawText(trimmed, bw * 0.5f, cy, tp);
            obstacleDirty = true;
        }
    }

    public void stampDemoArena() {
        pushWallUndo();
        synchronized (obsLock) {
            if (obstacleBitmap == null || obstacleCanvas == null) return;
            obstacleBitmap.eraseColor(Color.BLACK);
            float bw = obstacleBitmap.getWidth();
            float bh = obstacleBitmap.getHeight();
            wallPaint.setStrokeWidth(Math.max(10f, Math.min(bw, bh) * 0.032f));
            // Upper funnel + 3 bumper circles
            obstacleCanvas.drawLine(bw * 0.14f, bh * 0.30f, bw * 0.38f, bh * 0.42f, wallPaint);
            obstacleCanvas.drawLine(bw * 0.86f, bh * 0.30f, bw * 0.62f, bh * 0.42f, wallPaint);
            obstacleCanvas.drawCircle(bw * 0.50f, bh * 0.56f, Math.min(bw, bh) * 0.075f, wallFillPaint);
            obstacleCanvas.drawCircle(bw * 0.28f, bh * 0.70f, Math.min(bw, bh) * 0.055f, wallFillPaint);
            obstacleCanvas.drawCircle(bw * 0.72f, bh * 0.70f, Math.min(bw, bh) * 0.055f, wallFillPaint);
            obstacleDirty = true;
        }
    }

    public void clearWalls() {
        pushWallUndo();
        synchronized (obsLock) {
            if (obstacleBitmap != null) {
                obstacleBitmap.eraseColor(Color.BLACK);
                obstacleDirty = true;
            }
        }
    }

    // ---- Color Helper ----
    public float[] pickFluidColor(float seed, float speedNorm) {
        FluidConfig cfg = activeCfg();
        int mode = cfg.fluidColorMode;
        if (mode == FluidConfig.COLOR_SINGLE) {
            return argbToRgb(cfg.fluidColor1);
        } else if (mode == FluidConfig.COLOR_DUAL) {
            float t = 0.5f + 0.5f * (float) Math.sin(colorPhase * 1.4f + seed * 6.283f);
            return lerpRgb(argbToRgb(cfg.fluidColor1), argbToRgb(cfg.fluidColor2), t);
        } else if (mode == FluidConfig.COLOR_TRI) {
            float p = (colorPhase * 0.35f + seed) % 1f;
            if (p < 0f) p += 1f;
            if (p < 0.333f) return lerpRgb(argbToRgb(cfg.fluidColor1), argbToRgb(cfg.fluidColor2), p * 3f);
            if (p < 0.666f) return lerpRgb(argbToRgb(cfg.fluidColor2), argbToRgb(cfg.fluidColor3), (p - 0.333f) * 3f);
            return lerpRgb(argbToRgb(cfg.fluidColor3), argbToRgb(cfg.fluidColor1), (p - 0.666f) * 3f);
        } else if (mode == FluidConfig.COLOR_RAINBOW) {
            float hue = ((colorPhase * 0.25f + seed) % 1f) * 360f;
            int c = Color.HSVToColor(new float[]{hue, 0.90f, 1.0f});
            return argbToRgb(c);
        } else {
            float s = Math.max(0f, Math.min(1f, speedNorm));
            if (s < 0.5f) return lerpRgb(argbToRgb(cfg.fluidColor1), argbToRgb(cfg.fluidColor2), s * 2f);
            return lerpRgb(argbToRgb(cfg.fluidColor2), argbToRgb(cfg.fluidColor3), (s - 0.5f) * 2f);
        }
    }

    private static float[] argbToRgb(int color) {
        return new float[]{
                Color.red(color) / 255f,
                Color.green(color) / 255f,
                Color.blue(color) / 255f
        };
    }

    private static float[] lerpRgb(float[] a, float[] b, float t) {
        return new float[]{
                a[0] + (b[0] - a[0]) * t,
                a[1] + (b[1] - a[1]) * t,
                a[2] + (b[2] - a[2]) * t
        };
    }

    // ---- GLSurfaceView.Renderer ----
    @Override
    public void onSurfaceCreated(GL10 gl, EGLConfig eglConfig) {
        glErrCount = 0;
        String rendererStr = GLES30.glGetString(GLES30.GL_RENDERER);
        String vendorStr = GLES30.glGetString(GLES30.GL_VENDOR);
        String versionStr = GLES30.glGetString(GLES30.GL_VERSION);
        String extStr = GLES30.glGetString(GLES30.GL_EXTENSIONS);
        Log.i(TAG, "GL Vendor=" + vendorStr + " Renderer=" + rendererStr + " Version=" + versionStr);

        hasColorBufferFloatExt = extStr != null && extStr.contains("EXT_color_buffer_float");
        hasColorBufferHalfFloatExt = extStr != null && extStr.contains("EXT_color_buffer_half_float");
        Log.i(TAG, "Extensions: EXT_color_buffer_float=" + hasColorBufferFloatExt
                + " EXT_color_buffer_half_float=" + hasColorBufferHalfFloatExt);

        // Drain any stale GL error before probing formats
        drainGlErrors();
        boolean probedHalfFloat = (hasColorBufferFloatExt || hasColorBufferHalfFloatExt)
                && testFboFormat(GLES30.GL_RGBA16F, GLES30.GL_HALF_FLOAT);
        if (!probedHalfFloat && testFboFormat(GLES30.GL_RGBA16F, GLES30.GL_HALF_FLOAT)) {
            probedHalfFloat = true;
            Log.i(TAG, "RGBA16F FBO probe succeeded even without explicit extension string");
        }
        hasFloatRender = probedHalfFloat;
        if (hasFloatRender) {
            simInternalFmt = GLES30.GL_RGBA16F;
            simType = GLES30.GL_HALF_FLOAT;
            Log.i(TAG, "Using float fluid FBO format: GL_RGBA16F / GL_HALF_FLOAT");
        } else {
            simInternalFmt = GLES30.GL_RGBA8;
            simType = GLES30.GL_UNSIGNED_BYTE;
            Log.w(TAG, "Float FBO unavailable — falling back to GL_RGBA8 / GL_UNSIGNED_BYTE (CPU/VBO particles always active)");
        }

        float[] quad = {-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f};
        FloatBuffer qb = ByteBuffer.allocateDirect(quad.length * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
        qb.put(quad).position(0);
        int[] vaos = new int[2];
        GLES30.glGenVertexArrays(2, vaos, 0);
        quadVao = vaos[0];
        partVao = vaos[1];
        int[] vbos = new int[2];
        GLES30.glGenBuffers(2, vbos, 0);
        quadVbo = vbos[0];
        partVbo = vbos[1];
        checkGlError("genBuffers/VAO");

        GLES30.glBindVertexArray(quadVao);
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, quadVbo);
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, quad.length * 4, qb, GLES30.GL_STATIC_DRAW);
        GLES30.glEnableVertexAttribArray(0);
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, 0);

        // Particle VAO/VBO: 8 floats per vertex (pos2, vel2, color3, seed1)
        pBuf = ByteBuffer.allocateDirect(MAX_PARTICLES * 8 * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
        GLES30.glBindVertexArray(partVao);
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, partVbo);
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, MAX_PARTICLES * 8 * 4, null, GLES30.GL_DYNAMIC_DRAW);
        int stride = 8 * 4;
        GLES30.glEnableVertexAttribArray(0);
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, stride, 0);
        GLES30.glEnableVertexAttribArray(1);
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, stride, 2 * 4);
        GLES30.glEnableVertexAttribArray(2);
        GLES30.glVertexAttribPointer(2, 3, GLES30.GL_FLOAT, false, stride, 4 * 4);
        GLES30.glEnableVertexAttribArray(3);
        GLES30.glVertexAttribPointer(3, 1, GLES30.GL_FLOAT, false, stride, 7 * 4);
        GLES30.glBindVertexArray(0);
        checkGlError("setupParticleVAO");

        progCopy = linkProgram("copy", FluidShaders.BASE_VERT, FluidShaders.COPY_FRAG);
        progSplat = linkProgram("splat", FluidShaders.BASE_VERT, FluidShaders.SPLAT_FRAG);
        progForces = linkProgram("forces", FluidShaders.BASE_VERT, FluidShaders.FORCES_FRAG);
        progEmitterDye = linkProgram("emitterDye", FluidShaders.BASE_VERT, FluidShaders.EMITTER_DYE_FRAG);
        progCurl = linkProgram("curl", FluidShaders.BASE_VERT, FluidShaders.CURL_FRAG);
        progVorticity = linkProgram("vorticity", FluidShaders.BASE_VERT, FluidShaders.VORTICITY_FRAG);
        progDivergence = linkProgram("divergence", FluidShaders.BASE_VERT, FluidShaders.DIVERGENCE_FRAG);
        progPressure = linkProgram("pressure", FluidShaders.BASE_VERT, FluidShaders.PRESSURE_FRAG);
        progGradSub = linkProgram("gradSub", FluidShaders.BASE_VERT, FluidShaders.GRADIENT_SUB_FRAG);
        progAdvection = linkProgram("advection", FluidShaders.BASE_VERT, FluidShaders.ADVECTION_FRAG);
        progBloomPre = linkProgram("bloomPre", FluidShaders.BASE_VERT, FluidShaders.BLOOM_PREFILTER_FRAG);
        progBloomBlur = linkProgram("bloomBlur", FluidShaders.BASE_VERT, FluidShaders.BLOOM_BLUR_FRAG);
        progDisplay = linkProgram("display", FluidShaders.BASE_VERT, FluidShaders.DISPLAY_FRAG);
        progParticleDraw = linkProgram("particleDraw", FluidShaders.PARTICLE_VERT, FluidShaders.PARTICLE_FRAG);
        progFieldOverlay = linkProgram("fieldOverlay", FluidShaders.BASE_VERT, FluidShaders.FIELD_OVERLAY_FRAG);

        int[] texIds = new int[1];
        GLES30.glGenTextures(1, texIds, 0);
        obstacleTex = texIds[0];
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, obstacleTex);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE);
        checkGlError("obstacleTexInit");

        GLES30.glDisable(GLES30.GL_DEPTH_TEST);
        lastFrameNs = System.nanoTime();
        fpsTimerNs = lastFrameNs;
        initialized = true;
        Log.i(TAG, "onSurfaceCreated complete (particleDraw=" + progParticleDraw + ", display=" + progDisplay + ")");
    }

    @Override
    public void onSurfaceChanged(GL10 gl, int width, int height) {
        viewW = Math.max(1, width);
        viewH = Math.max(1, height);
        aspect = viewW / (float) viewH;
        Log.i(TAG, "onSurfaceChanged " + viewW + "x" + viewH + " (aspect=" + aspect + ")");
        ensureObstacleBitmap(viewW, viewH);
        uploadObstacleTexture();
        initFramebuffers();
        lastFrameNs = System.nanoTime();
    }

    private void initFramebuffers() {
        releaseFramebuffers();
        fluidFbosReady = false;
        FluidConfig cfg = config;
        int simRes = cfg.getGridSize();
        currentSimGrid = simRes;
        int simW, simH;
        if (viewW >= viewH) {
            simW = simRes;
            simH = Math.max(32, Math.round(simRes / aspect));
        } else {
            simH = simRes;
            simW = Math.max(32, Math.round(simRes * aspect));
        }
        int dyeW = Math.min(512, simW * 2);
        int dyeH = Math.min(512, simH * 2);
        int bloomW = Math.max(32, dyeW / 2);
        int bloomH = Math.max(32, dyeH / 2);

        if (tryBuildFluidFbos(simW, simH, dyeW, dyeH, bloomW, bloomH, simInternalFmt, simType)) {
            fluidFbosReady = true;
            return;
        }
        // Fallback: if RGBA16F failed completeness mid-allocation, retry cleanly with GL_RGBA8!
        if (simInternalFmt != GLES30.GL_RGBA8) {
            Log.w(TAG, "Float FBO set incomplete — retrying all fluid FBOs with GL_RGBA8");
            simInternalFmt = GLES30.GL_RGBA8;
            simType = GLES30.GL_UNSIGNED_BYTE;
            hasFloatRender = false;
            releaseFramebuffers();
            if (tryBuildFluidFbos(simW, simH, dyeW, dyeH, bloomW, bloomH, simInternalFmt, simType)) {
                fluidFbosReady = true;
                return;
            }
        }
        releaseFramebuffers();
        fluidFbosReady = false;
        Log.e(TAG, "All fluid FBO allocations failed — running CPU/VBO particle-only fallback!");
    }

    private boolean tryBuildFluidFbos(int simW, int simH, int dyeW, int dyeH,
                                      int bloomW, int bloomH, int fmt, int type) {
        velocity = createDoubleFBO(simW, simH, fmt, type, GLES30.GL_LINEAR);
        dye = createDoubleFBO(dyeW, dyeH, fmt, type, GLES30.GL_LINEAR);
        pressure = createDoubleFBO(simW, simH, fmt, type, GLES30.GL_NEAREST);
        divergence = createFBO(simW, simH, fmt, type, GLES30.GL_NEAREST);
        curl = createFBO(simW, simH, fmt, type, GLES30.GL_NEAREST);
        bloomA = createFBO(bloomW, bloomH, fmt, type, GLES30.GL_LINEAR);
        bloomB = createFBO(bloomW, bloomH, fmt, type, GLES30.GL_LINEAR);
        return velocity != null && dye != null && pressure != null
                && divergence != null && curl != null && bloomA != null && bloomB != null;
    }

    private void seedParticles() {
        particleEngine.seed();
    }

    private void uploadObstacleTexture() {
        synchronized (obsLock) {
            if (obstacleBitmap == null || obstacleTex == 0) return;
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, obstacleTex);
            GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, obstacleBitmap, 0);
            // Mirror obstacle mask to ParticleEngine grid for instant accurate particle bounce
            int bw = obstacleBitmap.getWidth();
            int bh = obstacleBitmap.getHeight();
            int grid = ParticleEngine.OBS_GRID;
            for (int gy = 0; gy < grid; gy++) {
                // OpenGL y=0 is bottom, Bitmap y=0 is top
                int by = Math.max(0, Math.min(bh - 1, Math.round((1f - gy / (float) (grid - 1)) * (bh - 1))));
                int row = gy * grid;
                for (int gx = 0; gx < grid; gx++) {
                    int bx = Math.max(0, Math.min(bw - 1, Math.round((gx / (float) (grid - 1)) * (bw - 1))));
                    particleEngine.obsMask[row + gx] = (byte) (Color.red(obstacleBitmap.getPixel(bx, by)) > 90 ? 1 : 0);
                }
            }
            obstacleDirty = false;
        }
    }

    @Override
    public void onDrawFrame(GL10 gl) {
        if (!initialized) return;

        long now = System.nanoTime();
        float rawDt = (now - lastFrameNs) / 1_000_000_000f;
        lastFrameNs = now;
        if (Float.isNaN(rawDt) || Float.isInfinite(rawDt) || rawDt <= 0f) rawDt = 0.016f;
        rawDt = Math.max(0.001f, Math.min(rawDt, 0.033f));

        frameCount++;
        if (now - fpsTimerNs >= 650_000_000L) {
            int fps = Math.round(frameCount * 1_000_000_000f / (now - fpsTimerNs));
            frameCount = 0;
            fpsTimerNs = now;
            if (fpsListener != null) fpsListener.onFps(fps);
        }

        FluidConfig cfg = activeCfg();
        if (pendingRebuildSim || currentSimGrid != config.getGridSize()) {
            pendingRebuildSim = false;
            initFramebuffers();
        }
        if (obstacleDirty) {
            uploadObstacleTexture();
        }
        if (pendingClearFluid) {
            pendingClearFluid = false;
            if (fluidFbosReady && velocity != null && dye != null && pressure != null) {
                clearFBO(velocity.read); clearFBO(velocity.write);
                clearFBO(dye.read); clearFBO(dye.write);
                clearFBO(pressure.read); clearFBO(pressure.write);
            }
            particleEngine.clearFlow();
        }
        if (pendingResetParticles) {
            pendingResetParticles = false;
            seedParticles();
        }

        // Strict final dt clamp so particles & fluid never explode to NaN even at high timeScale
        float dt = Math.max(0.001f, Math.min(rawDt * cfg.timeScale, 0.033f));
        float effAudioEnergy = cfg.audioEnabled ? Math.min(2.0f, audioEnergy * cfg.audioSensitivity) : 0f;
        float effAudioBass = cfg.audioEnabled ? Math.min(2.0f, audioBass * cfg.audioSensitivity) : 0f;
        boolean beatNow = false;
        if (audioBeat) {
            audioBeat = false;
            if (cfg.audioEnabled && (cfg.audioAffectsDye || cfg.audioAffectsForce)) beatNow = true;
        }

        // Pack field objects once per frame
        int fCount = 0;
        int eCount = 0;
        int selIdx = -1;
        synchronized (fieldsLock) {
            for (int i = 0; i < fields.size() && fCount < MAX_FIELDS; i++) {
                FieldObject f = fields.get(i);
                if (!f.enabled) continue;
                if (f.id == selectedFieldId) selIdx = fCount;
                int p4 = fCount * 4;
                fieldPosArr[p4] = f.x;
                fieldPosArr[p4 + 1] = f.y;
                fieldPosArr[p4 + 2] = f.angle;
                fieldPosArr[p4 + 3] = f.radius;
                fieldParamArr[p4] = f.type;
                fieldParamArr[p4 + 1] = f.strength * (1f + (cfg.audioAffectsForce ? audioBass * 0.6f : 0f));
                fieldParamArr[p4 + 2] = 0f;
                fieldParamArr[p4 + 3] = 0f;
                float[] fc = argbToRgb(f.color);
                fieldColorArr[p4] = fc[0];
                fieldColorArr[p4 + 1] = fc[1];
                fieldColorArr[p4 + 2] = fc[2];
                fieldColorArr[p4 + 3] = 1f;
                fCount++;

                if (f.type == FieldObject.TYPE_EMITTER) {
                    int e4 = eCount * 4;
                    emitPosArr[e4] = f.x;
                    emitPosArr[e4 + 1] = f.y;
                    emitPosArr[e4 + 2] = f.angle;
                    emitPosArr[e4 + 3] = f.radius;
                    emitColArr[e4] = fc[0];
                    emitColArr[e4 + 1] = fc[1];
                    emitColArr[e4 + 2] = fc[2];
                    emitColArr[e4 + 3] = f.strength * (1f + (cfg.audioAffectsDye ? effAudioEnergy * 0.7f : 0f));
                    eCount++;
                }
            }
        }

        boolean showFluid = fluidFbosReady && progDisplay != 0 && cfg.renderFluid();
        boolean showParticles = !fluidFbosReady || cfg.renderParticles();

        if (!cfg.paused) {
            simTime += dt;
            colorPhase += dt * 0.45f;

            // Optional Rain / Meteor Shower fun element
            if (cfg.funRain) {
                rainTimer += dt;
                if (rainTimer > 0.14f) {
                    rainTimer = 0f;
                    float rx = 0.08f + rng.nextFloat() * 0.84f;
                    float[] rgb = pickFluidColor(rng.nextFloat(), 0.7f);
                    float dMul = cfg.dyeIntensity * 0.38f;
                    queueSplat(rx, 0.96f, (rng.nextFloat() - 0.5f) * 60f, -420f,
                            rgb[0] * dMul, rgb[1] * dMul, rgb[2] * dMul,
                            cfg.brushRadius * 0.85f, 0, 0f, false, false);
                    queueParticleSpawn(rx, 0.96f, 0f, -0.025f, 5, 0.022f, 0.12f);
                }
            }

            // Autonomous ambient idle flow (off by default in Studio, gentle on Home/Timer)
            if (cfg.autoMotion) {
                float t = simTime * cfg.autoMotionSpeed;
                float inten = cfg.autoMotionIntensity * (1f + (cfg.audioAffectsForce ? effAudioBass * 0.7f : 0f));
                for (int i = 0; i < 2; i++) {
                    float ph = t * (0.7f + i * 0.31f) + i * 3.14f;
                    float x = 0.5f + 0.30f * (float) Math.sin(ph * 1.1f);
                    float y = 0.5f + 0.28f * (float) Math.cos(ph * 0.83f + i);
                    float dx = (float) Math.cos(ph * 1.3f) * 240f * inten;
                    float dy = (float) Math.sin(ph * 1.1f) * 240f * inten;
                    float[] rgb = pickFluidColor(i * 0.5f + (float) Math.sin(t * 0.2f) * 0.2f, inten * 0.5f);
                    float dyeMul = cfg.dyeIntensity * 0.13f * (1f + (cfg.audioAffectsDye ? effAudioEnergy * 0.6f : 0f));
                    applySplatInternal(x, y, dx, dy, rgb[0] * dyeMul, rgb[1] * dyeMul, rgb[2] * dyeMul,
                            cfg.brushRadius * 1.15f, 0, 0f, false, false, cfg.symmetryMode, showFluid);
                }
            }

            if (beatNow) {
                triggerBurst(1 + (effAudioBass > 1.1f ? 1 : 0));
            }

            SplatCmd cmd;
            int processed = 0;
            while ((cmd = splatQueue.poll()) != null && processed < 32) {
                processed++;
                applySplatInternal(cmd.x, cmd.y, cmd.dx, cmd.dy, cmd.r, cmd.g, cmd.b,
                        cmd.radius, cmd.mode, cmd.strength, cmd.dyeOnly, cmd.velOnly, cfg.symmetryMode, showFluid);
            }

            // Drain touch/burst particle spawn commands cleanly on the GL thread
            SpawnCmd sc;
            int spawned = 0;
            while ((sc = spawnQueue.poll()) != null && spawned < 32) {
                spawned++;
                if (showParticles) {
                    particleEngine.spawnBurst(sc.x, sc.y, sc.dx, sc.dy,
                            sc.amount, sc.spread, sc.speed,
                            cfg.particleCount, cfg.symmetryMode);
                }
            }

            // Fluid physics step (also drives particle coupling in Hybrid mode)
            if (showFluid) {
                stepFluid(cfg, dt, fCount, eCount);
            }

            // Dual-mode ParticleEngine physics step (works WITH and WITHOUT fluid!)
            if (showParticles) {
                stepParticles(cfg, dt, effAudioEnergy, fCount, !showFluid);
            }
        }

        // Bloom post-process (only when fluid visible)
        float effAudioGlow = (cfg.audioEnabled && cfg.audioAffectsGlow) ? effAudioEnergy : 0f;
        if (showFluid && (cfg.bloomIntensity > 0.005f || effAudioGlow > 0.05f)) {
            renderBloom();
        }

        // Display Render
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);
        GLES30.glViewport(0, 0, viewW, viewH);
        GLES30.glDisable(GLES30.GL_BLEND);

        float[] bg1 = argbToRgb(cfg.bgColor);
        if (fluidFbosReady && progDisplay != 0 && dye != null && bloomA != null && velocity != null) {
            GLES30.glUseProgram(progDisplay);
            bindTex(progDisplay, "uDye", 0, dye.read.tex);
            bindTex(progDisplay, "uBloom", 1, bloomA.tex);
            bindTex(progDisplay, "uObstacle", 2, obstacleTex);
            bindTex(progDisplay, "uVelocity", 3, velocity.read.tex);

            float[] bg2 = argbToRgb(cfg.bgColor2);
            float[] wallC = argbToRgb(cfg.wallColor);
            GLES30.glUniform3f(loc(progDisplay, "uBgColor"), bg1[0], bg1[1], bg1[2]);
            GLES30.glUniform3f(loc(progDisplay, "uBgColor2"), bg2[0], bg2[1], bg2[2]);
            GLES30.glUniform1i(loc(progDisplay, "uBgGradient"), cfg.bgGradientEnabled ? 1 : 0);
            GLES30.glUniform1i(loc(progDisplay, "uBlendMode"), cfg.blendMode);
            GLES30.glUniform1f(loc(progDisplay, "uFluidOpacity"), cfg.fluidOpacity);
            GLES30.glUniform1f(loc(progDisplay, "uBrightness"), cfg.brightness);
            GLES30.glUniform1i(loc(progDisplay, "uShowFluid"), showFluid ? 1 : 0);
            GLES30.glUniform1f(loc(progDisplay, "uBloomIntensity"), cfg.bloomIntensity);
            GLES30.glUniform1i(loc(progDisplay, "uShading"), cfg.shadingEnabled ? 1 : 0);
            GLES30.glUniform1f(loc(progDisplay, "uShadingStrength"), cfg.shadingStrength);
            GLES30.glUniform1f(loc(progDisplay, "uEdgeContrast"), cfg.edgeContrast);
            GLES30.glUniform3f(loc(progDisplay, "uWallColor"), wallC[0], wallC[1], wallC[2]);
            GLES30.glUniform1f(loc(progDisplay, "uWallOpacity"), cfg.wallOpacity);
            GLES30.glUniform1i(loc(progDisplay, "uWallStyle"), cfg.wallStyle);
            GLES30.glUniform2f(loc(progDisplay, "uTexelSize"), dye.read.texelX, dye.read.texelY);
            GLES30.glUniform1f(loc(progDisplay, "uAudioGlow"), effAudioGlow);
            drawQuad();
        } else {
            GLES30.glClearColor(bg1[0], bg1[1], bg1[2], 1f);
            GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT);
            checkGlError("fallbackClear");
        }

        // Draw CPU/VBO Particles (always works even without float FBOs!)
        if (showParticles && cfg.particleOpacity > 0.01f) {
            renderParticles(cfg, effAudioEnergy);
        }

        // Draw interactive Field Object vector icons (hidden during clean ambient override unless enabled)
        if (ambientOverride == null && cfg.showFieldIcons && cfg.fieldOpacity > 0.01f && fCount > 0) {
            renderFieldOverlay(cfg, fCount, selIdx);
        }

        ScreenshotCallback cb = screenshotCallback;
        if (cb != null) {
            screenshotCallback = null;
            cb.onCaptured(captureFramebuffer());
        }
    }

    private void stepFluid(FluidConfig cfg, float dt, int fCount, int eCount) {
        float gx = cfg.gravityX + (cfg.tiltEnabled ? tiltX * cfg.tiltSensitivity : 0f);
        float gy = cfg.gravityY + (cfg.tiltEnabled ? tiltY * cfg.tiltSensitivity : 0f);
        bindFBO(velocity.write);
        GLES30.glUseProgram(progForces);
        bindTex(progForces, "uVelocity", 0, velocity.read.tex);
        bindTex(progForces, "uDye", 1, dye.read.tex);
        bindTex(progForces, "uObstacle", 2, obstacleTex);
        GLES30.glUniform1f(loc(progForces, "uDt"), dt);
        GLES30.glUniform1f(loc(progForces, "uTime"), simTime);
        GLES30.glUniform1f(loc(progForces, "uAspectRatio"), aspect);
        GLES30.glUniform2f(loc(progForces, "uGravity"), gx, gy);
        GLES30.glUniform1f(loc(progForces, "uBuoyancy"), cfg.buoyancy);
        GLES30.glUniform1f(loc(progForces, "uTurbulence"), cfg.turbulence * (1f + audioEnergy * 0.4f));
        GLES30.glUniform1f(loc(progForces, "uTurbScale"), cfg.turbulenceScale);
        GLES30.glUniform1i(loc(progForces, "uFieldCount"), fCount);
        if (fCount > 0) {
            GLES30.glUniform4fv(loc(progForces, "uFieldPos"), fCount, fieldPosArr, 0);
            GLES30.glUniform4fv(loc(progForces, "uFieldParam"), fCount, fieldParamArr, 0);
        }
        drawQuad();
        velocity.swap();

        if (eCount > 0) {
            bindFBO(dye.write);
            GLES30.glUseProgram(progEmitterDye);
            bindTex(progEmitterDye, "uDye", 0, dye.read.tex);
            bindTex(progEmitterDye, "uObstacle", 1, obstacleTex);
            GLES30.glUniform1f(loc(progEmitterDye, "uAspectRatio"), aspect);
            GLES30.glUniform1f(loc(progEmitterDye, "uDt"), dt);
            GLES30.glUniform1f(loc(progEmitterDye, "uIntensity"), cfg.dyeIntensity);
            GLES30.glUniform1i(loc(progEmitterDye, "uFieldCount"), eCount);
            GLES30.glUniform4fv(loc(progEmitterDye, "uFieldPos"), eCount, emitPosArr, 0);
            GLES30.glUniform4fv(loc(progEmitterDye, "uFieldColor"), eCount, emitColArr, 0);
            drawQuad();
            dye.swap();
        }

        bindFBO(curl);
        GLES30.glUseProgram(progCurl);
        GLES30.glUniform2f(loc(progCurl, "uTexelSize"), velocity.read.texelX, velocity.read.texelY);
        bindTex(progCurl, "uVelocity", 0, velocity.read.tex);
        drawQuad();

        bindFBO(velocity.write);
        GLES30.glUseProgram(progVorticity);
        GLES30.glUniform2f(loc(progVorticity, "uTexelSize"), velocity.read.texelX, velocity.read.texelY);
        bindTex(progVorticity, "uVelocity", 0, velocity.read.tex);
        bindTex(progVorticity, "uCurl", 1, curl.tex);
        bindTex(progVorticity, "uObstacle", 2, obstacleTex);
        GLES30.glUniform1f(loc(progVorticity, "uCurlStrength"), cfg.vorticity);
        GLES30.glUniform1f(loc(progVorticity, "uDt"), dt);
        drawQuad();
        velocity.swap();

        bindFBO(divergence);
        GLES30.glUseProgram(progDivergence);
        GLES30.glUniform2f(loc(progDivergence, "uTexelSize"), velocity.read.texelX, velocity.read.texelY);
        bindTex(progDivergence, "uVelocity", 0, velocity.read.tex);
        bindTex(progDivergence, "uObstacle", 1, obstacleTex);
        drawQuad();

        bindFBO(pressure.write);
        GLES30.glUseProgram(progCopy);
        bindTex(progCopy, "uTexture", 0, pressure.read.tex);
        GLES30.glUniform1f(loc(progCopy, "uValue"), cfg.pressure);
        drawQuad();
        pressure.swap();

        GLES30.glUseProgram(progPressure);
        GLES30.glUniform2f(loc(progPressure, "uTexelSize"), velocity.read.texelX, velocity.read.texelY);
        bindTex(progPressure, "uDivergence", 1, divergence.tex);
        bindTex(progPressure, "uObstacle", 2, obstacleTex);
        int iters = Math.max(4, Math.min(40, cfg.pressureIterations));
        for (int i = 0; i < iters; i++) {
            bindFBO(pressure.write);
            bindTex(progPressure, "uPressure", 0, pressure.read.tex);
            drawQuad();
            pressure.swap();
        }

        bindFBO(velocity.write);
        GLES30.glUseProgram(progGradSub);
        GLES30.glUniform2f(loc(progGradSub, "uTexelSize"), velocity.read.texelX, velocity.read.texelY);
        bindTex(progGradSub, "uPressure", 0, pressure.read.tex);
        bindTex(progGradSub, "uVelocity", 1, velocity.read.tex);
        bindTex(progGradSub, "uObstacle", 2, obstacleTex);
        drawQuad();
        velocity.swap();

        bindFBO(velocity.write);
        GLES30.glUseProgram(progAdvection);
        GLES30.glUniform2f(loc(progAdvection, "uTexelSize"), velocity.read.texelX, velocity.read.texelY);
        bindTex(progAdvection, "uVelocity", 0, velocity.read.tex);
        bindTex(progAdvection, "uSource", 1, velocity.read.tex);
        bindTex(progAdvection, "uObstacle", 2, obstacleTex);
        GLES30.glUniform1f(loc(progAdvection, "uDt"), dt);
        GLES30.glUniform1f(loc(progAdvection, "uDissipation"), cfg.velocityDissipation);
        GLES30.glUniform1f(loc(progAdvection, "uDiffusion"), 0f);
        drawQuad();
        velocity.swap();

        bindFBO(dye.write);
        GLES30.glUseProgram(progAdvection);
        GLES30.glUniform2f(loc(progAdvection, "uTexelSize"), dye.read.texelX, dye.read.texelY);
        bindTex(progAdvection, "uVelocity", 0, velocity.read.tex);
        bindTex(progAdvection, "uSource", 1, dye.read.tex);
        bindTex(progAdvection, "uObstacle", 2, obstacleTex);
        GLES30.glUniform1f(loc(progAdvection, "uDt"), dt);
        GLES30.glUniform1f(loc(progAdvection, "uDissipation"), cfg.dyeDissipation);
        GLES30.glUniform1f(loc(progAdvection, "uDiffusion"), cfg.diffusion);
        drawQuad();
        dye.swap();
    }

    private void applySplatInternal(float x, float y, float dx, float dy,
                                    float r, float g, float b, float radius,
                                    int mode, float strength, boolean dyeOnly, boolean velOnly,
                                    int symmetry, boolean updateGpu) {
        if (updateGpu) {
            GLES30.glUseProgram(progSplat);
            GLES30.glUniform1f(loc(progSplat, "uAspectRatio"), aspect);
            GLES30.glUniform2f(loc(progSplat, "uPoint"), x, y);
            GLES30.glUniform1f(loc(progSplat, "uRadius"), Math.max(0.0005f, radius));
            GLES30.glUniform1i(loc(progSplat, "uSymmetry"), symmetry);
            bindTex(progSplat, "uObstacle", 1, obstacleTex);

            if (!dyeOnly) {
                bindFBO(velocity.write);
                bindTex(progSplat, "uTarget", 0, velocity.read.tex);
                GLES30.glUniform3f(loc(progSplat, "uColor"), dx, dy, 0f);
                GLES30.glUniform1i(loc(progSplat, "uMode"), mode);
                GLES30.glUniform1f(loc(progSplat, "uStrength"), strength);
                drawQuad();
                velocity.swap();
            }
            if (!velOnly && mode == 0) {
                bindFBO(dye.write);
                bindTex(progSplat, "uTarget", 0, dye.read.tex);
                GLES30.glUniform3f(loc(progSplat, "uColor"), r, g, b);
                GLES30.glUniform1i(loc(progSplat, "uMode"), 0);
                GLES30.glUniform1f(loc(progSplat, "uStrength"), 0f);
                drawQuad();
                dye.swap();
            }
        }

        // Mirror every splat (including symmetry!) into ParticleEngine's advected flow & color grid
        float flowDx = dyeOnly ? 0f : dx;
        float flowDy = dyeOnly ? 0f : dy;
        float flowR = velOnly ? 0f : r;
        float flowG = velOnly ? 0f : g;
        float flowB = velOnly ? 0f : b;
        particleEngine.addFlowSplat(x, y, flowDx, flowDy, flowR, flowG, flowB, radius, mode, strength, symmetry);
    }

    private void stepParticles(FluidConfig cfg, float dt, float audioEnergy, int fCount, boolean particlesOnly) {
        float gx = (cfg.gravityX + (cfg.tiltEnabled ? tiltX * cfg.tiltSensitivity : 0f)) * 0.28f;
        float gy = (cfg.gravityY + (cfg.tiltEnabled ? tiltY * cfg.tiltSensitivity : 0f) + cfg.particleGravity) * 0.34f;
        float audioBoost = cfg.audioAffectsParticles ? (1f + audioEnergy * 0.85f) : 1f;
        int count = Math.max(100, Math.min(MAX_PARTICLES, cfg.particleCount));

        particleEngine.step(
                dt, aspect, count, !particlesOnly,
                cfg.particleFluidCoupling, cfg.particleDrag, cfg.particleBounce,
                gx, gy,
                cfg.turbulence, cfg.turbulenceScale,
                cfg.funRain, cfg.funPulse, audioBoost,
                fieldPosArr, fieldParamArr, fCount,
                cfg.symmetryMode
        );
    }

    private void renderBloom() {
        bindFBO(bloomA);
        GLES30.glUseProgram(progBloomPre);
        bindTex(progBloomPre, "uTexture", 0, dye.read.tex);
        GLES30.glUniform1f(loc(progBloomPre, "uThreshold"), 0.68f);
        drawQuad();

        GLES30.glUseProgram(progBloomBlur);
        for (int i = 0; i < 2; i++) {
            bindFBO(bloomB);
            bindTex(progBloomBlur, "uTexture", 0, bloomA.tex);
            GLES30.glUniform2f(loc(progBloomBlur, "uDirection"), bloomA.texelX * 1.5f, 0f);
            drawQuad();

            bindFBO(bloomA);
            bindTex(progBloomBlur, "uTexture", 0, bloomB.tex);
            GLES30.glUniform2f(loc(progBloomBlur, "uDirection"), 0f, bloomB.texelY * 1.5f);
            drawQuad();
        }
    }

    private void renderParticles(FluidConfig cfg, float audioEnergy) {
        int count = Math.min(MAX_PARTICLES, cfg.particleCount);
        if (count <= 0 || progParticleDraw == 0 || partVao == 0 || partVbo == 0) return;
        float[] oc = argbToRgb(cfg.particleColor);
        float[] bg = argbToRgb(cfg.bgColor);
        boolean isLightBg = (bg[0] * 0.299f + bg[1] * 0.587f + bg[2] * 0.114f) > 0.58f;
        int cm = cfg.particleColorMode;

        // Pack live particle vertex buffer (pos2, vel2, color3, seed1)
        for (int i = 0; i < count; i++) {
            float x = particleEngine.u[i];
            float y = particleEngine.v[i];
            float vx = particleEngine.vx[i];
            float vy = particleEngine.vy[i];
            float seed = particleEngine.seed[i];
            float cr, cg, cb;
            if (cm == FluidConfig.PCOLOR_OBJECT) {
                cr = oc[0]; cg = oc[1]; cb = oc[2];
            } else if (cm == FluidConfig.PCOLOR_FLUID) {
                particleEngine.sampleFlowColor(x, y, flowColorTmp);
                float d = flowColorTmp[3];
                if (d > 0.05f) {
                    float mix = Math.min(1f, d * 1.25f);
                    cr = oc[0] * (1f - mix) + Math.min(1f, flowColorTmp[0]) * mix;
                    cg = oc[1] * (1f - mix) + Math.min(1f, flowColorTmp[1]) * mix;
                    cb = oc[2] * (1f - mix) + Math.min(1f, flowColorTmp[2]) * mix;
                } else {
                    cr = oc[0] * 0.85f; cg = oc[1] * 0.85f; cb = oc[2] * 0.85f;
                }
            } else if (cm == FluidConfig.PCOLOR_VELOCITY) {
                float spd = (float) Math.sqrt(vx * vx + vy * vy) * 1.85f;
                float[] rgb = pickFluidColor(seed * 0.35f + Math.min(0.65f, spd), spd);
                cr = rgb[0]; cg = rgb[1]; cb = rgb[2];
            } else { // Rainbow
                float hue = ((seed + colorPhase * 0.25f) % 1f) * 360f;
                int c = Color.HSVToColor(new float[]{hue < 0 ? hue + 360f : hue, 0.82f, 1f});
                cr = Color.red(c) / 255f; cg = Color.green(c) / 255f; cb = Color.blue(c) / 255f;
            }
            int o = i * 8;
            pVerts[o] = x;      pVerts[o + 1] = y;
            pVerts[o + 2] = vx; pVerts[o + 3] = vy;
            pVerts[o + 4] = cr; pVerts[o + 5] = cg; pVerts[o + 6] = cb;
            pVerts[o + 7] = seed;
        }
        pBuf.clear();
        pBuf.put(pVerts, 0, count * 8);
        pBuf.flip();

        GLES30.glDisable(GLES30.GL_DEPTH_TEST);
        GLES30.glDisable(GLES30.GL_CULL_FACE);
        GLES30.glEnable(GLES30.GL_BLEND);
        boolean isAdditive = !isLightBg && (cfg.blendMode == FluidConfig.BLEND_ADDITIVE || cfg.blendMode == FluidConfig.BLEND_SCREEN);
        if (isAdditive) {
            GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE);
        } else {
            GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA);
        }

        GLES30.glUseProgram(progParticleDraw);
        float densityScale = Math.max(1.0f, Math.min(viewW, viewH) / 480f);
        int lPointSize = loc(progParticleDraw, "uPointSize");
        int lAudioPulse = loc(progParticleDraw, "uAudioPulse");
        int lShape = loc(progParticleDraw, "uShape");
        int lOpacity = loc(progParticleDraw, "uOpacity");
        int lBrightness = loc(progParticleDraw, "uBrightness");
        int lGlow = loc(progParticleDraw, "uGlow");

        if (lPointSize >= 0) GLES30.glUniform1f(lPointSize, cfg.particleSize * densityScale);
        if (lAudioPulse >= 0) GLES30.glUniform1f(lAudioPulse, cfg.audioAffectsParticles ? audioEnergy : 0f);
        if (lShape >= 0) GLES30.glUniform1i(lShape, cfg.particleShape);
        float pOp = cfg.particleOpacity * (isAdditive ? 0.80f : 1.0f);
        if (lOpacity >= 0) GLES30.glUniform1f(lOpacity, Math.min(1f, pOp));
        if (lBrightness >= 0) GLES30.glUniform1f(lBrightness, isLightBg ? Math.max(0.75f, cfg.particleBrightness) : cfg.particleBrightness);
        if (lGlow >= 0) GLES30.glUniform1f(lGlow, isLightBg ? cfg.particleGlow * 0.35f : cfg.particleGlow);

        GLES30.glBindVertexArray(partVao);
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, partVbo);
        GLES30.glBufferSubData(GLES30.GL_ARRAY_BUFFER, 0, count * 8 * 4, pBuf);
        GLES30.glDrawArrays(GLES30.GL_POINTS, 0, count);
        checkGlError("drawParticles");
        GLES30.glBindVertexArray(0);
        GLES30.glDisable(GLES30.GL_BLEND);
    }

    private void renderFieldOverlay(FluidConfig cfg, int count, int selIdx) {
        if (progFieldOverlay == 0) return;
        GLES30.glEnable(GLES30.GL_BLEND);
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA);
        GLES30.glUseProgram(progFieldOverlay);
        GLES30.glUniform1f(loc(progFieldOverlay, "uAspectRatio"), aspect);
        GLES30.glUniform1f(loc(progFieldOverlay, "uTime"), simTime);
        GLES30.glUniform1f(loc(progFieldOverlay, "uOpacity"), cfg.fieldOpacity);
        float[] ft = argbToRgb(cfg.fieldColor);
        GLES30.glUniform3f(loc(progFieldOverlay, "uFieldTint"), ft[0], ft[1], ft[2]);
        GLES30.glUniform1i(loc(progFieldOverlay, "uFieldCount"), count);
        GLES30.glUniform1i(loc(progFieldOverlay, "uSelectedIdx"), selIdx);
        GLES30.glUniform4fv(loc(progFieldOverlay, "uFieldPos"), count, fieldPosArr, 0);
        GLES30.glUniform4fv(loc(progFieldOverlay, "uFieldParam"), count, fieldParamArr, 0);
        GLES30.glUniform4fv(loc(progFieldOverlay, "uFieldColor"), count, fieldColorArr, 0);
        drawQuad();
        GLES30.glDisable(GLES30.GL_BLEND);
    }

    private Bitmap captureFramebuffer() {
        ByteBuffer buf = ByteBuffer.allocateDirect(viewW * viewH * 4).order(ByteOrder.nativeOrder());
        GLES30.glReadPixels(0, 0, viewW, viewH, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf);
        int[] src = new int[viewW * viewH];
        int[] dst = new int[viewW * viewH];
        buf.asIntBuffer().get(src);
        for (int y = 0; y < viewH; y++) {
            int srcOff = (viewH - 1 - y) * viewW;
            int dstOff = y * viewW;
            for (int x = 0; x < viewW; x++) {
                int p = src[srcOff + x];
                int r = p & 0xFF;
                int g = (p >> 8) & 0xFF;
                int b = (p >> 16) & 0xFF;
                dst[dstOff + x] = 0xFF000000 | (r << 16) | (g << 8) | b;
            }
        }
        return Bitmap.createBitmap(dst, viewW, viewH, Bitmap.Config.ARGB_8888);
    }

    private void bindFBO(FBO fbo) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo.fbo);
        GLES30.glViewport(0, 0, fbo.width, fbo.height);
    }

    private void clearFBO(FBO fbo) {
        bindFBO(fbo);
        GLES30.glClearColor(0f, 0f, 0f, 1f);
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT);
    }

    private void bindTex(int prog, String name, int unit, int tex) {
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex);
        GLES30.glUniform1i(loc(prog, name), unit);
    }

    private int loc(int prog, String name) {
        return GLES30.glGetUniformLocation(prog, name);
    }

    private void drawQuad() {
        GLES30.glBindVertexArray(quadVao);
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4);
        checkGlError("drawQuad");
        GLES30.glBindVertexArray(0);
    }

    private void drainGlErrors() {
        int guard = 0;
        while (GLES30.glGetError() != GLES30.GL_NO_ERROR && guard++ < 16) {
            // discard stale error before capability probe
        }
    }

    private void checkGlError(String op) {
        int err;
        while ((err = GLES30.glGetError()) != GLES30.GL_NO_ERROR) {
            if (glErrCount < MAX_GL_ERR_LOGS) {
                glErrCount++;
                Log.e(TAG, op + " GL error: 0x" + Integer.toHexString(err) + " (" + glErrorName(err) + ")");
                if (glErrCount == MAX_GL_ERR_LOGS) {
                    Log.w(TAG, "Suppressing further GL error logs for this surface session");
                }
            }
        }
    }

    private static String glErrorName(int err) {
        switch (err) {
            case GLES30.GL_INVALID_ENUM: return "GL_INVALID_ENUM";
            case GLES30.GL_INVALID_VALUE: return "GL_INVALID_VALUE";
            case GLES30.GL_INVALID_OPERATION: return "GL_INVALID_OPERATION";
            case GLES30.GL_INVALID_FRAMEBUFFER_OPERATION: return "GL_INVALID_FRAMEBUFFER_OPERATION";
            case GLES30.GL_OUT_OF_MEMORY: return "GL_OUT_OF_MEMORY";
            default: return "UNKNOWN";
        }
    }

    private boolean testFboFormat(int internalFmt, int type) {
        drainGlErrors();
        int[] tex = new int[1];
        int[] fbo = new int[1];
        GLES30.glGenTextures(1, tex, 0);
        GLES30.glGenFramebuffers(1, fbo, 0);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex[0]);
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, internalFmt, 8, 8, 0, GLES30.GL_RGBA, type, null);
        int texErr = GLES30.glGetError();
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST);
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo[0]);
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0,
                GLES30.GL_TEXTURE_2D, tex[0], 0);
        int status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER);
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);
        GLES30.glDeleteFramebuffers(1, fbo, 0);
        GLES30.glDeleteTextures(1, tex, 0);
        boolean ok = (texErr == GLES30.GL_NO_ERROR) && (status == GLES30.GL_FRAMEBUFFER_COMPLETE);
        Log.i(TAG, "testFboFormat(0x" + Integer.toHexString(internalFmt) + ", 0x" + Integer.toHexString(type)
                + "): texErr=0x" + Integer.toHexString(texErr) + " status=0x" + Integer.toHexString(status) + " ok=" + ok);
        return ok;
    }

    private FBO createFBO(int w, int h, int internalFmt, int type, int filter) {
        if (w <= 0 || h <= 0) return null;
        FBO f = new FBO();
        f.width = w;
        f.height = h;
        f.texelX = 1f / w;
        f.texelY = 1f / h;

        int[] tex = new int[1];
        GLES30.glGenTextures(1, tex, 0);
        f.tex = tex[0];
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, f.tex);
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, internalFmt, w, h, 0, GLES30.GL_RGBA, type, null);
        int texErr = GLES30.glGetError();
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, filter);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, filter);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE);

        int[] fbo = new int[1];
        GLES30.glGenFramebuffers(1, fbo, 0);
        f.fbo = fbo[0];
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, f.fbo);
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0,
                GLES30.GL_TEXTURE_2D, f.tex, 0);
        int status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER);
        if (texErr != GLES30.GL_NO_ERROR || status != GLES30.GL_FRAMEBUFFER_COMPLETE) {
            Log.e(TAG, "createFBO failed (" + w + "x" + h + ", fmt=0x" + Integer.toHexString(internalFmt)
                    + "): texErr=0x" + Integer.toHexString(texErr) + " status=0x" + Integer.toHexString(status));
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);
            GLES30.glDeleteFramebuffers(1, new int[]{f.fbo}, 0);
            GLES30.glDeleteTextures(1, new int[]{f.tex}, 0);
            return null;
        }
        GLES30.glClearColor(0f, 0f, 0f, 1f);
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT);
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);
        checkGlError("createFBO");
        return f;
    }

    private DoubleFBO createDoubleFBO(int w, int h, int internalFmt, int type, int filter) {
        FBO r = createFBO(w, h, internalFmt, type, filter);
        if (r == null) return null;
        FBO wr = createFBO(w, h, internalFmt, type, filter);
        if (wr == null) {
            deleteFBO(r);
            return null;
        }
        DoubleFBO d = new DoubleFBO();
        d.read = r;
        d.write = wr;
        return d;
    }

    private void deleteFBO(FBO f) {
        if (f == null) return;
        GLES30.glDeleteFramebuffers(1, new int[]{f.fbo}, 0);
        GLES30.glDeleteTextures(1, new int[]{f.tex}, 0);
    }

    private void releaseFramebuffers() {
        if (velocity != null) { deleteFBO(velocity.read); deleteFBO(velocity.write); velocity = null; }
        if (dye != null) { deleteFBO(dye.read); deleteFBO(dye.write); dye = null; }
        if (pressure != null) { deleteFBO(pressure.read); deleteFBO(pressure.write); pressure = null; }
        deleteFBO(divergence); divergence = null;
        deleteFBO(curl); curl = null;
        deleteFBO(bloomA); bloomA = null;
        deleteFBO(bloomB); bloomB = null;
        fluidFbosReady = false;
    }

    public void release() {
        releaseFramebuffers();
        if (obstacleTex != 0) {
            GLES30.glDeleteTextures(1, new int[]{obstacleTex}, 0);
            obstacleTex = 0;
        }
        synchronized (obsLock) {
            while (!undoStack.isEmpty()) undoStack.pop().recycle();
            if (obstacleBitmap != null) { obstacleBitmap.recycle(); obstacleBitmap = null; }
        }
        initialized = false;
    }

    private int compileShader(String label, int type, String src) {
        int s = GLES30.glCreateShader(type);
        if (s == 0) {
            Log.e(TAG, "glCreateShader failed for " + label);
            checkGlError("glCreateShader:" + label);
            return 0;
        }
        GLES30.glShaderSource(s, src);
        GLES30.glCompileShader(s);
        int[] ok = new int[1];
        GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0);
        String log = GLES30.glGetShaderInfoLog(s);
        if (ok[0] == 0) {
            Log.e(TAG, "Shader compile FAILED [" + label + "]: " + log);
            GLES30.glDeleteShader(s);
            return 0;
        } else if (log != null && !log.trim().isEmpty()) {
            Log.w(TAG, "Shader compile info [" + label + "]: " + log);
        }
        checkGlError("compileShader:" + label);
        return s;
    }

    private int linkProgram(String label, String vert, String frag) {
        int vs = compileShader(label + ".vert", GLES30.GL_VERTEX_SHADER, vert);
        int fs = compileShader(label + ".frag", GLES30.GL_FRAGMENT_SHADER, frag);
        if (vs == 0 || fs == 0) {
            if (vs != 0) GLES30.glDeleteShader(vs);
            if (fs != 0) GLES30.glDeleteShader(fs);
            Log.e(TAG, "Skipping program link [" + label + "] due to shader compile failure");
            return 0;
        }
        int p = GLES30.glCreateProgram();
        if (p == 0) {
            Log.e(TAG, "glCreateProgram failed for " + label);
            GLES30.glDeleteShader(vs);
            GLES30.glDeleteShader(fs);
            return 0;
        }
        GLES30.glAttachShader(p, vs);
        GLES30.glAttachShader(p, fs);
        GLES30.glLinkProgram(p);
        int[] ok = new int[1];
        GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0);
        String log = GLES30.glGetProgramInfoLog(p);
        GLES30.glDeleteShader(vs);
        GLES30.glDeleteShader(fs);
        if (ok[0] == 0) {
            Log.e(TAG, "Program link FAILED [" + label + "]: " + log);
            GLES30.glDeleteProgram(p);
            return 0;
        } else if (log != null && !log.trim().isEmpty()) {
            Log.w(TAG, "Program link info [" + label + "]: " + log);
        }
        checkGlError("linkProgram:" + label);
        return p;
    }
}
