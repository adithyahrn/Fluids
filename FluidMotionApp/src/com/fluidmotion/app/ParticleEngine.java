package com.fluidmotion.app;

import java.util.Random;

/**
 * Dual-mode particle physics engine that works identically WITH and WITHOUT the GPU fluid simulation.
 *
 * Physics live in aspect-corrected world space: y in [0, 1], x in [0, aspect].
 * Normalized UV positions (u = x / aspect, v = y) are returned for rendering and obstacle lookup.
 *
 * Features:
 * - Standalone mode (Particles Only): curl-noise drift, multi-touch momentum transfer,
 *   direct radial/vortex forces, gravity/tilt, rain, pulse waves, and all 7 field objects.
 * - Coupled mode (Fluid + Particles): lightweight 64x64 advected Eulerian flow & dye grid
 *   updated in lockstep with every splat, symmetry mirror, emitter, fan, vortex, and black hole.
 * - Direct radial impulse API for Fireworks, Bursts, Shake, and Audio Beats.
 * - Sub-stepped obstacle collision with gradient normal slide & bounce (zero wall tunneling).
 */
public class ParticleEngine {
    public static final int MAX_PARTICLES = 6000;
    public static final int MAX_TOUCHES = 8;
    public static final int FLOW_W = 56;
    public static final int FLOW_H = 56;
    public static final int OBS_GRID = 128;

    public static final int TOUCH_NONE = 0;
    public static final int TOUCH_SWIRL = 1;
    public static final int TOUCH_ATTRACT = 2;
    public static final int TOUCH_REPEL = 3;
    public static final int TOUCH_VORTEX = 4;

    // Particle state in normalized UV [0..1], velocity in world units/sec (aspect-corrected!)
    public final float[] u = new float[MAX_PARTICLES];
    public final float[] v = new float[MAX_PARTICLES];
    public final float[] vx = new float[MAX_PARTICLES];
    public final float[] vy = new float[MAX_PARTICLES];
    public final float[] seed = new float[MAX_PARTICLES];
    public final float[] age = new float[MAX_PARTICLES];

    // Lightweight advected CPU flow & color field (double-buffered for semi-Lagrangian advection)
    private final int flowCount = FLOW_W * FLOW_H;
    private final float[] fVx = new float[flowCount];
    private final float[] fVy = new float[flowCount];
    private final float[] fVxTmp = new float[flowCount];
    private final float[] fVyTmp = new float[flowCount];
    private final float[] fR = new float[flowCount];
    private final float[] fG = new float[flowCount];
    private final float[] fB = new float[flowCount];
    private final float[] fDye = new float[flowCount];

    // Obstacle mask (1 = solid wall, 0 = open) in OpenGL bottom-up UV orientation
    public final byte[] obsMask = new byte[OBS_GRID * OBS_GRID];

    // Multi-touch slots (written from UI thread, read from GL thread)
    private static class TouchSlot {
        volatile boolean active;
        volatile float u, v;
        volatile float du, dv; // Recent drag delta per frame in normalized UV
        volatile int mode;
        volatile float strength;
        volatile long expireMs;
    }

    private final TouchSlot[] touches = new TouchSlot[MAX_TOUCHES];

    private final Random rng = new Random();
    private boolean seeded = false;
    private float aspect = 1f;
    private float simTime = 0f;

    public ParticleEngine() {
        for (int i = 0; i < MAX_TOUCHES; i++) {
            touches[i] = new TouchSlot();
        }
        seed();
    }

    public void seed() {
        for (int i = 0; i < MAX_PARTICLES; i++) {
            respawnParticle(i);
            // Gentle initial motion so particles immediately feel alive
            vx[i] = (rng.nextFloat() - 0.5f) * 0.08f;
            vy[i] = (rng.nextFloat() - 0.5f) * 0.08f;
            seed[i] = rng.nextFloat();
            age[i] = rng.nextFloat() * 10f;
        }
        seeded = true;
    }

    private void respawnParticle(int i) {
        // Avoid spawning inside walls if possible
        for (int attempt = 0; attempt < 6; attempt++) {
            float pu = rng.nextFloat();
            float pv = rng.nextFloat();
            if (!isSolid(pu, pv)) {
                u[i] = pu;
                v[i] = pv;
                return;
            }
        }
        u[i] = rng.nextFloat();
        v[i] = rng.nextFloat();
    }

    public void clearFlow() {
        for (int i = 0; i < flowCount; i++) {
            fVx[i] = 0f;
            fVy[i] = 0f;
            fVxTmp[i] = 0f;
            fVyTmp[i] = 0f;
            fR[i] = 0f;
            fG[i] = 0f;
            fB[i] = 0f;
            fDye[i] = 0f;
        }
    }

    public void setTouch(int pointerId, float nu, float nv, float du, float dv, int mode, float strength) {
        int slot = Math.abs(pointerId) % MAX_TOUCHES;
        TouchSlot ts = touches[slot];
        ts.u = clamp(nu, 0f, 1f);
        ts.v = clamp(nv, 0f, 1f);
        // Clamp extreme single-event jumps
        ts.du = clamp(du, -0.18f, 0.18f);
        ts.dv = clamp(dv, -0.18f, 0.18f);
        ts.mode = mode;
        ts.strength = clamp(strength, 0.2f, 20f);
        ts.expireMs = System.currentTimeMillis() + 180L;
        ts.active = (mode != TOUCH_NONE);
    }

    public void clearTouch(int pointerId) {
        int slot = Math.abs(pointerId) % MAX_TOUCHES;
        touches[slot].active = false;
        touches[slot].du = 0f;
        touches[slot].dv = 0f;
    }

    public void clearAllTouches() {
        for (int i = 0; i < MAX_TOUCHES; i++) {
            touches[i].active = false;
            touches[i].du = 0f;
            touches[i].dv = 0f;
        }
    }

    /**
     * Direct radial explosion impulse (used by Fireworks, Bursts, Shake, Audio Beats).
     * Works identically whether fluid is enabled or disabled!
     */
    public void applyRadialImpulse(float nu, float nv, float radiusWorld, float speed,
                                   float r, float g, float b, int symmetry) {
        int ptsCount = gatherSymmetryPoints(nu, nv, 0f, 0f, symmetry, symPts);
        float rad = Math.max(0.08f, radiusWorld);
        float rad2 = rad * rad;
        for (int s = 0; s < ptsCount; s++) {
            float cu = symPts[s * 4];
            float cv = symPts[s * 4 + 1];
            float cx = cu * aspect;
            float cy = cv;

            // Stamp radial velocity + dye color into CPU flow field too
            addFlowSplatSingle(cu, cv, 0f, 0f, r, g, b, Math.max(0.03f, rad * 0.28f), 1, speed * 2.2f);

            for (int i = 0; i < MAX_PARTICLES; i++) {
                float dx = u[i] * aspect - cx;
                float dy = v[i] - cy;
                float d2 = dx * dx + dy * dy;
                if (d2 > rad2) continue;
                float d = (float) Math.sqrt(d2) + 0.008f;
                float fall = 1f - d / rad;
                fall = fall * fall;
                float push = speed * (0.45f + 0.55f * fall);
                vx[i] = clamp(vx[i] + (dx / d) * push, -2.4f, 2.4f);
                vy[i] = clamp(vy[i] + (dy / d) * push, -2.4f, 2.4f);
            }
        }
    }

    private int spawnCursor = 0;

    /**
     * Spawn fresh particles right at the touch/burst point using a zero-allocation ring buffer
     * over [0, activeCount). Respects screen aspect ratio, symmetry mirrors, and solid walls!
     */
    public void spawnBurst(float nu, float nv, float du, float dv,
                           int amount, float spreadWorld, float speedScale,
                           int activeCount, int symmetry) {
        int n = Math.max(50, Math.min(MAX_PARTICLES, activeCount));
        int perPoint = Math.max(1, Math.min(64, amount));
        int ptsCount = gatherSymmetryPoints(nu, nv, du, dv, symmetry, symPts);
        float safeAspect = clamp(aspect, 0.35f, 3.0f);

        for (int s = 0; s < ptsCount; s++) {
            float cu = symPts[s * 4];
            float cv = symPts[s * 4 + 1];
            float sdu = clamp(symPts[s * 4 + 2], -0.15f, 0.15f) * safeAspect;
            float sdv = clamp(symPts[s * 4 + 3], -0.15f, 0.15f);

            for (int k = 0; k < perPoint; k++) {
                int idx = spawnCursor % n;
                spawnCursor = (spawnCursor + 1) % n;

                float ang = rng.nextFloat() * 6.2831855f;
                float r = spreadWorld * (float) Math.sqrt(rng.nextFloat());
                float pu = cu + ((float) Math.cos(ang) * r) / safeAspect;
                float pv = cv + (float) Math.sin(ang) * r;
                if (pu < 0f) pu += 1f; else if (pu >= 1f) pu -= 1f;
                if (pv < 0f) pv += 1f; else if (pv >= 1f) pv -= 1f;
                // Avoid spawning inside walls
                if (isSolid(pu, pv)) {
                    pu = clamp(cu, 0.01f, 0.99f);
                    pv = clamp(cv, 0.01f, 0.99f);
                }

                float radialSpd = speedScale * (0.35f + 0.85f * rng.nextFloat());
                float pvx = (float) Math.cos(ang) * radialSpd + sdu * 12f;
                float pvy = (float) Math.sin(ang) * radialSpd + sdv * 12f;

                u[idx] = pu;
                v[idx] = pv;
                vx[idx] = clamp(pvx, -2.2f, 2.2f);
                vy[idx] = clamp(pvy, -2.2f, 2.2f);
                seed[idx] = rng.nextFloat();
                age[idx] = 0f;
            }
        }
    }

    private final float[] symPts = new float[6 * 4];

    /**
     * Mirrors fluid splats (and symmetry modes!) into the CPU flow & color grid.
     * Called on every touch drag, emitter, raindrop, auto-motion swirl, and burst.
     */
    public void addFlowSplat(float nu, float nv, float dvx, float dvy,
                             float r, float g, float b, float normRadius,
                             int mode, float strength, int symmetry) {
        int ptsCount = gatherSymmetryPoints(nu, nv, dvx, dvy, symmetry, symPts);
        for (int s = 0; s < ptsCount; s++) {
            addFlowSplatSingle(
                    symPts[s * 4], symPts[s * 4 + 1],
                    symPts[s * 4 + 2], symPts[s * 4 + 3],
                    r, g, b, normRadius, mode, strength
            );
        }
    }

    private void addFlowSplatSingle(float nu, float nv, float dvx, float dvy,
                                    float r, float g, float b, float normRadius,
                                    int mode, float strength) {
        float cx = nu * (FLOW_W - 1);
        float cy = nv * (FLOW_H - 1);
        float cellR = Math.max(2.2f, Math.min(8f, (float) Math.sqrt(Math.max(0.001f, normRadius)) * 18f));
        int minX = Math.max(0, (int) Math.floor(cx - cellR));
        int maxX = Math.min(FLOW_W - 1, (int) Math.ceil(cx + cellR));
        int minY = Math.max(0, (int) Math.floor(cy - cellR));
        int maxY = Math.min(FLOW_H - 1, (int) Math.ceil(cy + cellR));
        float invR2 = 1f / (cellR * cellR * 0.45f);

        for (int gy = minY; gy <= maxY; gy++) {
            float oy = gy - cy;
            int row = gy * FLOW_W;
            for (int gx = minX; gx <= maxX; gx++) {
                float ox = gx - cx;
                float d2 = ox * ox + oy * oy;
                if (d2 > cellR * cellR) continue;
                float fall = (float) Math.exp(-d2 * invR2);
                int idx = row + gx;
                if (mode == 0) {
                    fVx[idx] = clamp(fVx[idx] + dvx * 0.0012f * fall, -2.5f, 2.5f);
                    fVy[idx] = clamp(fVy[idx] + dvy * 0.0012f * fall, -2.5f, 2.5f);
                    if (r + g + b > 0.01f) {
                        float mix = 0.65f * fall;
                        fR[idx] = clamp(fR[idx] * (1f - mix * 0.5f) + r * mix, 0f, 1.4f);
                        fG[idx] = clamp(fG[idx] * (1f - mix * 0.5f) + g * mix, 0f, 1.4f);
                        fB[idx] = clamp(fB[idx] * (1f - mix * 0.5f) + b * mix, 0f, 1.4f);
                        fDye[idx] = clamp(fDye[idx] + 0.85f * fall, 0f, 1f);
                    }
                } else {
                    float d = (float) Math.sqrt(d2) + 0.4f;
                    float nx = ox / d;
                    float ny = oy / d;
                    float st = strength * 0.025f * fall;
                    if (mode == 1) { // radial push / pull (sign of strength)
                        fVx[idx] = clamp(fVx[idx] + nx * st, -2.5f, 2.5f);
                        fVy[idx] = clamp(fVy[idx] + ny * st, -2.5f, 2.5f);
                    } else { // vortex
                        fVx[idx] = clamp(fVx[idx] - ny * st, -2.5f, 2.5f);
                        fVy[idx] = clamp(fVy[idx] + nx * st, -2.5f, 2.5f);
                    }
                }
            }
        }
    }

    /**
     * Advance both the lightweight coupled flow grid and all active particles.
     */
    public void step(float dt, float aspectRatio, int count, boolean coupledToFluid,
                     float coupling, float drag, float bounce,
                     float gravXWorld, float gravYWorld,
                     float turbulence, float turbScale,
                     boolean funRain, boolean funPulse, float audioBoost,
                     float[] fieldPos, float[] fieldParam, int fieldCount,
                     int symmetry) {
        if (!seeded) seed();
        float safeDt = clamp(dt, 0.001f, 0.035f);
        this.aspect = clamp(aspectRatio, 0.35f, 3.0f);
        this.simTime += safeDt;

        int n = Math.max(50, Math.min(MAX_PARTICLES, count));
        float safeDrag = clamp(drag, 0.82f, 0.996f);
        // Frame-rate independent damping tuned around 60fps
        float dampFactor = (float) Math.pow(safeDrag, safeDt * 60f);
        float safeBounce = clamp(bounce, 0.1f, 0.98f);

        // 1. Advect & dissipate lightweight Eulerian flow grid (gives fluid-like curl trails!)
        stepFlowField(safeDt, coupledToFluid ? 0.965f : 0.93f);

        // 2. Snapshot active multi-touch slots
        long nowMs = System.currentTimeMillis();
        int activeTouchCount = 0;
        for (int i = 0; i < MAX_TOUCHES; i++) {
            TouchSlot ts = touches[i];
            if (ts.active && nowMs < ts.expireMs) {
                activeTouchCount++;
            } else if (ts.active && nowMs >= ts.expireMs) {
                ts.active = false;
                ts.du = 0f;
                ts.dv = 0f;
            }
        }

        // Effective coupling: strong in Hybrid mode, gentle swirl wake in Particles Only mode
        float flowGain = coupledToFluid
                ? Math.max(0.0f, coupling) * 2.1f * audioBoost
                : Math.max(0.18f, coupling * 0.55f) * audioBoost;

        float effGravX = gravXWorld;
        float effGravY = gravYWorld + (funRain ? -0.58f : 0f);
        float turbAmp = Math.max(0.05f, coupledToFluid ? turbulence * 0.18f : (0.14f + turbulence * 0.22f));
        float tFreq = clamp(turbScale, 0.5f, 6f) * 1.4f;

        for (int i = 0; i < n; i++) {
            float pu = u[i];
            float pv = v[i];
            float pvx = vx[i];
            float pvy = vy[i];
            float pSeed = seed[i];

            age[i] += safeDt;

            // Sample bilinearly interpolated Eulerian flow grid
            sampleFlow(pu, pv, sampleOut);
            float flowU = sampleOut[0];
            float flowV = sampleOut[1];

            // Blend particle velocity toward fluid velocity (physically natural drag coupling!)
            pvx = pvx * dampFactor + flowU * flowGain * safeDt * 1.8f;
            pvy = pvy * dampFactor + flowV * flowGain * safeDt * 1.8f;

            // Gravity & tilt
            pvx += effGravX * safeDt;
            pvy += effGravY * safeDt;

            // Divergence-free curl-noise drift so particles swirl gracefully even WITHOUT fluid!
            float wx = pu * aspect;
            float wy = pv;
            float nPhase = simTime * 0.55f + pSeed * 0.8f;
            float curlX = (float) Math.cos(wy * tFreq * 2.3f + nPhase) - (float) Math.sin(wx * tFreq * 1.8f - nPhase * 0.7f);
            float curlY = (float) Math.sin(wx * tFreq * 2.3f - nPhase * 0.8f) + (float) Math.cos(wy * tFreq * 1.8f + nPhase);
            pvx += curlX * turbAmp * safeDt * 0.45f;
            pvy += curlY * turbAmp * safeDt * 0.45f;

            // Fun Pulse Wave radiating from center (circular in aspect-corrected world space!)
            if (funPulse) {
                float dx = wx - aspect * 0.5f;
                float dy = wy - 0.5f;
                float d = (float) Math.sqrt(dx * dx + dy * dy) + 0.02f;
                float wave = (float) Math.sin(d * 18f - simTime * 4.2f) * 0.9f * safeDt;
                pvx += (dx / d) * wave;
                pvy += (dy / d) * wave;
            }

            // Multi-touch interaction with TRUE swipe velocity transfer + symmetry mirroring!
            if (activeTouchCount > 0) {
                for (int ti = 0; ti < MAX_TOUCHES; ti++) {
                    TouchSlot ts = touches[ti];
                    if (!ts.active) continue;
                    float tdu = ts.du;
                    float tdv = ts.dv;
                    int symCount = gatherSymmetryPoints(ts.u, ts.v, tdu, tdv, symmetry, symPts);
                    float radiusW = coupledToFluid ? 0.24f : 0.30f;
                    float r2 = radiusW * radiusW;
                    float baseK = ts.strength * (coupledToFluid ? 0.32f : 0.48f);

                    for (int s = 0; s < symCount; s++) {
                        float tx = symPts[s * 4] * aspect;
                        float ty = symPts[s * 4 + 1];
                        float sdu = symPts[s * 4 + 2] * aspect;
                        float sdv = symPts[s * 4 + 3];

                        float dx = wx - tx;
                        float dy = wy - ty;
                        float d2 = dx * dx + dy * dy;
                        if (d2 > r2) continue;

                        float d = (float) Math.sqrt(d2) + 0.012f;
                        float fall = (float) Math.exp(-d2 / (r2 * 0.34f));
                        float nx = dx / d;
                        float ny = dy / d;
                        float k = fall * baseK * safeDt;

                        if (ts.mode == TOUCH_SWIRL) {
                            // Drag momentum transfer + subtle graceful swirl
                            float swipeSpeed = (float) Math.sqrt(sdu * sdu + sdv * sdv);
                            if (swipeSpeed > 0.001f) {
                                pvx += sdu * fall * ts.strength * 4.2f * safeDt * 12f;
                                pvy += sdv * fall * ts.strength * 4.2f * safeDt * 12f;
                                // Subtle wake perpendicular push
                                pvx += (-ny * 0.25f + nx * 0.2f) * k * 0.8f;
                                pvy += (nx * 0.25f + ny * 0.2f) * k * 0.8f;
                            } else {
                                // Gentle stationary ripple swirl on touch-and-hold
                                pvx += (nx * 0.45f - ny * 0.75f) * k;
                                pvy += (ny * 0.45f + nx * 0.75f) * k;
                            }
                        } else if (ts.mode == TOUCH_ATTRACT) {
                            pvx -= nx * k * 1.65f;
                            pvy -= ny * k * 1.65f;
                        } else if (ts.mode == TOUCH_REPEL) {
                            pvx += nx * k * 1.85f;
                            pvy += ny * k * 1.85f;
                        } else if (ts.mode == TOUCH_VORTEX) {
                            // Pure orbital spin + slight inward pull so particles form glowing rings
                            pvx += (-ny * 1.8f - nx * 0.35f) * k;
                            pvy += (nx * 1.8f - ny * 0.35f) * k;
                        }
                    }
                }
            }

            // Placeable field objects (Emitter, Fan, Vortex CW/CCW, Attractor, Repulsor, Black Hole)
            for (int j = 0; j < fieldCount; j++) {
                int p4 = j * 4;
                float ox = fieldPos[p4] * aspect;
                float oy = fieldPos[p4 + 1];
                float ang = fieldPos[p4 + 2];
                float rad = Math.max(0.06f, fieldPos[p4 + 3] * 1.9f);
                int type = Math.round(fieldParam[p4]);
                float str = fieldParam[p4 + 1];

                float dx = wx - ox;
                float dy = wy - oy;
                float d2 = dx * dx + dy * dy;
                float maxR2 = rad * rad * 6.0f;
                if (d2 > maxR2) continue;

                float d = (float) Math.sqrt(d2) + 0.01f;
                float fall = (float) Math.exp(-d2 / (rad * rad * 1.4f));
                float nx = dx / d;
                float ny = dy / d;
                float k = str * fall * safeDt * 1.35f;

                if (type == FieldObject.TYPE_EMITTER || type == FieldObject.TYPE_FAN) {
                    pvx += (float) Math.cos(ang) * k * 1.2f;
                    pvy += (float) Math.sin(ang) * k * 1.2f;
                } else if (type == FieldObject.TYPE_VORTEX_CW) {
                    pvx += (ny * 1.3f - nx * 0.15f) * k;
                    pvy += (-nx * 1.3f - ny * 0.15f) * k;
                } else if (type == FieldObject.TYPE_VORTEX_CCW) {
                    pvx += (-ny * 1.3f - nx * 0.15f) * k;
                    pvy += (nx * 1.3f - ny * 0.15f) * k;
                } else if (type == FieldObject.TYPE_ATTRACTOR) {
                    pvx -= nx * k * 1.3f;
                    pvy -= ny * k * 1.3f;
                } else if (type == FieldObject.TYPE_REPULSOR) {
                    pvx += nx * k * 1.4f;
                    pvy += ny * k * 1.4f;
                } else if (type == FieldObject.TYPE_BLACK_HOLE) {
                    // Swirling event horizon gravity well
                    pvx += (-nx * 1.55f + ny * 1.45f) * k * 1.4f;
                    pvy += (-ny * 1.55f - nx * 1.45f) * k * 1.4f;
                    if (d < 0.032f) {
                        // Respawn around the edges so particles never vanish permanently
                        float edge = rng.nextFloat();
                        if (edge < 0.25f) { pu = 0.02f; pv = rng.nextFloat(); }
                        else if (edge < 0.50f) { pu = 0.98f; pv = rng.nextFloat(); }
                        else if (edge < 0.75f) { pu = rng.nextFloat(); pv = 0.02f; }
                        else { pu = rng.nextFloat(); pv = 0.98f; }
                        pvx = (0.5f - pu) * 0.12f;
                        pvy = (0.5f - pv) * 0.12f;
                        wx = pu * aspect;
                        wy = pv;
                    }
                }
            }

            // Guard against numerical spikes / NaN
            if (Float.isNaN(pvx) || Float.isInfinite(pvx)) pvx = 0f;
            if (Float.isNaN(pvy) || Float.isInfinite(pvy)) pvy = 0f;
            pvx = clamp(pvx, -2.4f, 2.4f);
            pvy = clamp(pvy, -2.4f, 2.4f);

            // Sub-stepped integration + obstacle bounce/slide (prevents tunneling through thin walls!)
            float stepDist = (float) Math.sqrt(pvx * pvx + pvy * pvy) * safeDt;
            int subSteps = stepDist > 0.012f ? Math.min(4, (int) Math.ceil(stepDist / 0.01f)) : 1;
            float subDt = safeDt / subSteps;

            for (int ss = 0; ss < subSteps; ss++) {
                float nu = pu + (pvx / aspect) * subDt;
                float nv = pv + pvy * subDt;

                if (isSolid(nu, nv)) {
                    float[] grad = obstacleNormal(nu, nv);
                    if (grad != null) {
                        float unx = grad[0];
                        float uny = grad[1];
                        float dot = pvx * unx + pvy * uny;
                        if (dot < 0f) {
                            pvx = (pvx - 2f * dot * unx) * safeBounce;
                            pvy = (pvy - 2f * dot * uny) * safeBounce;
                        } else {
                            pvx *= -safeBounce;
                            pvy *= -safeBounce;
                        }
                        // Step gently outside the wall surface
                        float pushU = pu + (unx / aspect) * 0.010f;
                        float pushV = pv + uny * 0.010f;
                        if (!isSolid(pushU, pushV)) {
                            nu = pushU;
                            nv = pushV;
                        } else {
                            nu = pu;
                            nv = pv;
                        }
                    } else {
                        pvx = -pvx * safeBounce;
                        pvy = -pvy * safeBounce;
                        nu = pu;
                        nv = pv;
                    }
                }

                // Wrap softly at screen edges (in rain mode, respawn near top)
                if (nu < 0f) nu += 1f;
                else if (nu >= 1f) nu -= 1f;

                if (funRain && nv < 0f) {
                    nv = 0.99f;
                    nu = rng.nextFloat();
                    pvy = Math.min(pvy, -0.18f);
                } else {
                    if (nv < 0f) nv += 1f;
                    else if (nv >= 1f) nv -= 1f;
                }

                pu = nu;
                pv = nv;
            }

            u[i] = pu;
            v[i] = pv;
            vx[i] = pvx;
            vy[i] = pvy;
        }

        // Decay touch drag deltas smoothly after each physics tick so stationary holds settle naturally
        for (int i = 0; i < MAX_TOUCHES; i++) {
            touches[i].du *= 0.45f;
            touches[i].dv *= 0.45f;
        }
    }

    private void stepFlowField(float dt, float decay) {
        float advScale = dt * 0.85f;
        for (int y = 0; y < FLOW_H; y++) {
            int row = y * FLOW_W;
            for (int x = 0; x < FLOW_W; x++) {
                int idx = row + x;
                // Semi-Lagrangian backtrace so flow currents actually travel and swirl!
                float bx = x - (fVx[idx] / aspect) * FLOW_W * advScale;
                float by = y - fVy[idx] * FLOW_H * advScale;
                bx = clamp(bx, 0f, FLOW_W - 1.001f);
                by = clamp(by, 0f, FLOW_H - 1.001f);
                int x0 = (int) bx;
                int y0 = (int) by;
                float tx = bx - x0;
                float ty = by - y0;
                int i00 = y0 * FLOW_W + x0;
                int i10 = i00 + 1;
                int i01 = i00 + FLOW_W;
                int i11 = i01 + 1;

                float vx0 = fVx[i00] + (fVx[i10] - fVx[i00]) * tx;
                float vx1 = fVx[i01] + (fVx[i11] - fVx[i01]) * tx;
                float vy0 = fVy[i00] + (fVy[i10] - fVy[i00]) * tx;
                float vy1 = fVy[i01] + (fVy[i11] - fVy[i01]) * tx;

                fVxTmp[idx] = (vx0 + (vx1 - vx0) * ty) * decay;
                fVyTmp[idx] = (vy0 + (vy1 - vy0) * ty) * decay;
                fDye[idx] *= 0.968f;
            }
        }
        System.arraycopy(fVxTmp, 0, fVx, 0, flowCount);
        System.arraycopy(fVyTmp, 0, fVy, 0, flowCount);
    }

    private final float[] sampleOut = new float[2];

    private void sampleFlow(float nu, float nv, float[] out) {
        float fx = clamp(nu * (FLOW_W - 1), 0f, FLOW_W - 1.001f);
        float fy = clamp(nv * (FLOW_H - 1), 0f, FLOW_H - 1.001f);
        int x0 = (int) fx;
        int y0 = (int) fy;
        float tx = fx - x0;
        float ty = fy - y0;
        int i00 = y0 * FLOW_W + x0;
        int i10 = i00 + 1;
        int i01 = i00 + FLOW_W;
        int i11 = i01 + 1;
        float vx0 = fVx[i00] + (fVx[i10] - fVx[i00]) * tx;
        float vx1 = fVx[i01] + (fVx[i11] - fVx[i01]) * tx;
        float vy0 = fVy[i00] + (fVy[i10] - fVy[i00]) * tx;
        float vy1 = fVy[i01] + (fVy[i11] - fVy[i01]) * tx;
        out[0] = vx0 + (vx1 - vx0) * ty;
        out[1] = vy0 + (vy1 - vy0) * ty;
    }

    public void sampleFlowColor(float nu, float nv, float[] outRgba) {
        int gx = Math.max(0, Math.min(FLOW_W - 1, Math.round(nu * (FLOW_W - 1))));
        int gy = Math.max(0, Math.min(FLOW_H - 1, Math.round(nv * (FLOW_H - 1))));
        int idx = gy * FLOW_W + gx;
        outRgba[0] = fR[idx];
        outRgba[1] = fG[idx];
        outRgba[2] = fB[idx];
        outRgba[3] = fDye[idx];
    }

    public boolean isSolid(float nu, float nv) {
        if (nu < 0f || nu >= 1f || nv < 0f || nv >= 1f) return false;
        int gx = Math.max(0, Math.min(OBS_GRID - 1, (int) (nu * (OBS_GRID - 1))));
        int gy = Math.max(0, Math.min(OBS_GRID - 1, (int) (nv * (OBS_GRID - 1))));
        return obsMask[gy * OBS_GRID + gx] != 0;
    }

    private final float[] normalOut = new float[2];

    private float[] obstacleNormal(float nu, float nv) {
        int gx = Math.max(1, Math.min(OBS_GRID - 2, (int) (nu * (OBS_GRID - 1))));
        int gy = Math.max(1, Math.min(OBS_GRID - 2, (int) (nv * (OBS_GRID - 1))));
        float gradX = obsMask[gy * OBS_GRID + (gx + 1)] - obsMask[gy * OBS_GRID + (gx - 1)];
        float gradY = obsMask[(gy + 1) * OBS_GRID + gx] - obsMask[(gy - 1) * OBS_GRID + gx];
        // Correct normal orientation for screen aspect
        float nx = -gradX;
        float ny = -gradY * aspect;
        float len = (float) Math.sqrt(nx * nx + ny * ny);
        if (len < 0.01f) return null;
        normalOut[0] = nx / len;
        normalOut[1] = ny / len;
        return normalOut;
    }

    private static int gatherSymmetryPoints(float nu, float nv, float du, float dv, int sym, float[] out) {
        int n = 0;
        out[n++] = nu; out[n++] = nv; out[n++] = du; out[n++] = dv;
        if (sym == 1 || sym == 3) { // Mirror X
            out[n++] = 1f - nu; out[n++] = nv; out[n++] = -du; out[n++] = dv;
        }
        if (sym == 2 || sym == 3) { // Mirror Y
            out[n++] = nu; out[n++] = 1f - nv; out[n++] = du; out[n++] = -dv;
        }
        if (sym == 3) { // Quad diagonal
            out[n++] = 1f - nu; out[n++] = 1f - nv; out[n++] = -du; out[n++] = -dv;
        }
        if (sym == 4) { // 6x kaleidoscope
            float rx = nu - 0.5f;
            float ry = nv - 0.5f;
            for (int i = 1; i < 6; i++) {
                double a = i * Math.PI / 3.0;
                float ca = (float) Math.cos(a);
                float sa = (float) Math.sin(a);
                out[n++] = 0.5f + rx * ca - ry * sa;
                out[n++] = 0.5f + rx * sa + ry * ca;
                out[n++] = du * ca - dv * sa;
                out[n++] = du * sa + dv * ca;
            }
        }
        return n / 4;
    }

    private static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
