package com.fluidmotion.app;

import android.content.SharedPreferences;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.service.wallpaper.WallpaperService;
import android.view.MotionEvent;
import android.view.SurfaceHolder;

import javax.microedition.khronos.egl.EGL10;
import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.egl.EGLContext;
import javax.microedition.khronos.egl.EGLDisplay;
import javax.microedition.khronos.egl.EGLSurface;

public class FluidWallpaperService extends WallpaperService {
    @Override
    public Engine onCreateEngine() {
        return new FluidEngine();
    }

    private class FluidEngine extends Engine implements SensorEventListener,
            SharedPreferences.OnSharedPreferenceChangeListener {
        private static final int EGL_CONTEXT_CLIENT_VERSION = 0x3098;
        private static final int EGL_OPENGL_ES2_BIT = 0x0004;
        private static final int EGL_OPENGL_ES3_BIT = 0x0040;

        private GLThread glThread;
        private FluidRenderer renderer;
        private FluidConfig config;
        private SensorManager sensorManager;
        private Sensor accelerometer;
        private SharedPreferences prefs;

        private float lastTouchX = 0.5f, lastTouchY = 0.5f;
        private float touchSeed = 0.1f;
        private float smoothAx = 0f, smoothAy = 0f;
        private long lastShakeMs = 0L;

        @Override
        public void onCreate(SurfaceHolder surfaceHolder) {
            super.onCreate(surfaceHolder);
            setTouchEventsEnabled(true);
            prefs = getSharedPreferences(PresetStore.PREFS_NAME, MODE_PRIVATE);
            prefs.registerOnSharedPreferenceChangeListener(this);

            config = PresetStore.loadActiveConfig(FluidWallpaperService.this);
            renderer = new FluidRenderer(config);
            renderer.setFields(PresetStore.loadActiveFields(FluidWallpaperService.this));

            sensorManager = (SensorManager) getSystemService(SENSOR_SERVICE);
            if (sensorManager != null) {
                accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            }
        }

        @Override
        public void onSharedPreferenceChanged(SharedPreferences sharedPreferences, String key) {
            if (PresetStore.KEY_CONFIG_VERSION.equals(key) || PresetStore.KEY_ACTIVE_CONFIG.equals(key)) {
                config = PresetStore.loadActiveConfig(FluidWallpaperService.this);
                if (renderer != null) {
                    renderer.setConfig(config);
                    renderer.setFields(PresetStore.loadActiveFields(FluidWallpaperService.this));
                }
            }
        }

        @Override
        public void onSurfaceCreated(SurfaceHolder holder) {
            super.onSurfaceCreated(holder);
            startGLThread(holder);
        }

        @Override
        public void onSurfaceChanged(SurfaceHolder holder, int format, int width, int height) {
            super.onSurfaceChanged(holder, format, width, height);
            if (glThread != null) glThread.onResize(width, height);
        }

        @Override
        public void onVisibilityChanged(boolean visible) {
            super.onVisibilityChanged(visible);
            android.util.Log.i("FluidiaGL", "Wallpaper onVisibilityChanged visible=" + visible);
            if (visible && renderer != null) renderer.resetFrameTimer();
            if (glThread != null) glThread.setPaused(!visible);
            if (visible && sensorManager != null && accelerometer != null) {
                sensorManager.registerListener(this, accelerometer, SensorManager.SENSOR_DELAY_GAME);
            } else if (sensorManager != null) {
                sensorManager.unregisterListener(this);
            }
        }

        @Override
        public void onTouchEvent(MotionEvent event) {
            super.onTouchEvent(event);
            if (renderer == null || glThread == null || config == null) return;
            int w = Math.max(1, glThread.width);
            int h = Math.max(1, glThread.height);
            int action = event.getActionMasked();
            int idx = event.getActionIndex();
            int pid = event.getPointerId(idx);
            float nx = event.getX(idx) / w;
            float ny = 1f - (event.getY(idx) / h);
            if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
                lastTouchX = nx;
                lastTouchY = ny;
                touchSeed = (float) Math.random();
                float[] rgb = renderer.pickFluidColor(touchSeed, 0.5f);
                float dMul = config.dyeIntensity * 0.45f;
                renderer.queueSplat(nx, ny, 0f, 0f, rgb[0] * dMul, rgb[1] * dMul,
                        rgb[2] * dMul, config.brushRadius, 0, 0f, false, false);
                renderer.setParticleTouch(pid, nx, ny, 0f, 0f, ParticleEngine.TOUCH_SWIRL, config.particleTouchForce);
                if (config.renderParticles()) {
                    boolean pOnly = (config.simMode == FluidConfig.SIM_PARTICLES_ONLY);
                    renderer.queueParticleSpawn(nx, ny, 0f, 0f, pOnly ? 20 : 12, pOnly ? 0.035f : 0.028f, pOnly ? 0.34f : 0.25f);
                }
            } else if (action == MotionEvent.ACTION_MOVE) {
                for (int i = 0; i < event.getPointerCount(); i++) {
                    int mpid = event.getPointerId(i);
                    float mx = event.getX(i) / w;
                    float my = 1f - (event.getY(i) / h);
                    float dx = mx - lastTouchX;
                    float dy = my - lastTouchY;
                    float spd = (float) Math.hypot(dx, dy) * 30f;
                    float[] rgb = renderer.pickFluidColor(touchSeed, spd);
                    float fScale = config.forceStrength * 820f;
                    float dMul = config.dyeIntensity * (0.22f + Math.min(0.45f, spd * 0.25f));
                    renderer.queueSplat(mx, my, dx * fScale, dy * fScale,
                            rgb[0] * dMul,
                            rgb[1] * dMul,
                            rgb[2] * dMul,
                            config.brushRadius, 0, 0f, false, false);
                    renderer.setParticleTouch(mpid, mx, my, dx, dy, ParticleEngine.TOUCH_SWIRL,
                            config.particleTouchForce * (0.75f + Math.min(1.4f, spd * 0.45f)));
                    if (config.renderParticles()) {
                        boolean pOnly = (config.simMode == FluidConfig.SIM_PARTICLES_ONLY);
                        int trail = (pOnly ? 4 : 3) + Math.min(6, (int) (spd * 2.4f));
                        renderer.queueParticleSpawn(mx, my, dx, dy, trail, pOnly ? 0.022f : 0.018f, 0.16f + Math.min(0.28f, spd * 0.08f));
                    }
                    if (i == 0) {
                        lastTouchX = mx;
                        lastTouchY = my;
                    }
                }
            } else if (action == MotionEvent.ACTION_POINTER_UP) {
                renderer.clearParticleTouch(pid);
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                renderer.clearParticleTouch();
            }
        }

        @Override
        public void onSensorChanged(SensorEvent event) {
            if (event.sensor.getType() != Sensor.TYPE_ACCELEROMETER || renderer == null) return;
            float ax = event.values[0], ay = event.values[1], az = event.values[2];
            smoothAx = smoothAx * 0.85f + ax * 0.15f;
            smoothAy = smoothAy * 0.85f + ay * 0.15f;
            renderer.setTiltGravity(-smoothAx * 0.16f, -smoothAy * 0.16f);
            if (config != null && config.shakeBurstEnabled) {
                float mag = (float) Math.sqrt(ax * ax + ay * ay + az * az) - SensorManager.GRAVITY_EARTH;
                long now = System.currentTimeMillis();
                if (Math.abs(mag) > 13.5f && (now - lastShakeMs) > 850L) {
                    lastShakeMs = now;
                    renderer.triggerBurst(4);
                }
            }
        }

        @Override
        public void onAccuracyChanged(Sensor sensor, int accuracy) {}

        @Override
        public void onSurfaceDestroyed(SurfaceHolder holder) {
            stopGLThread();
            super.onSurfaceDestroyed(holder);
        }

        @Override
        public void onDestroy() {
            stopGLThread();
            if (sensorManager != null) sensorManager.unregisterListener(this);
            if (prefs != null) prefs.unregisterOnSharedPreferenceChangeListener(this);
            super.onDestroy();
        }

        private void startGLThread(SurfaceHolder holder) {
            stopGLThread();
            glThread = new GLThread(holder, renderer);
            glThread.start();
        }

        private void stopGLThread() {
            if (glThread != null) {
                glThread.requestStop();
                glThread = null;
            }
        }

        private class GLThread extends Thread {
            final SurfaceHolder holder;
            final FluidRenderer renderer;
            volatile boolean running = true;
            volatile boolean paused = false;
            volatile int width = 1, height = 1;
            volatile boolean sizeChanged = true;

            GLThread(SurfaceHolder holder, FluidRenderer renderer) {
                super("FluidiaWallpaperGL");
                this.holder = holder;
                this.renderer = renderer;
            }

            void onResize(int w, int h) {
                width = Math.max(1, w);
                height = Math.max(1, h);
                sizeChanged = true;
                synchronized (this) { notifyAll(); }
            }

            void setPaused(boolean p) {
                paused = p;
                if (!p) renderer.resetFrameTimer();
                synchronized (this) { notifyAll(); }
            }

            void requestStop() {
                running = false;
                synchronized (this) { notifyAll(); }
                try { join(800); } catch (InterruptedException ignored) {}
            }

            @Override
            public void run() {
                EGL10 egl = (EGL10) EGLContext.getEGL();
                EGLDisplay display = egl.eglGetDisplay(EGL10.EGL_DEFAULT_DISPLAY);
                int[] version = new int[2];
                if (!egl.eglInitialize(display, version)) {
                    android.util.Log.e("FluidiaGL", "Wallpaper eglInitialize failed: 0x" + Integer.toHexString(egl.eglGetError()));
                    return;
                }

                int[] configSpec = {
                        EGL10.EGL_RED_SIZE, 8,
                        EGL10.EGL_GREEN_SIZE, 8,
                        EGL10.EGL_BLUE_SIZE, 8,
                        EGL10.EGL_ALPHA_SIZE, 8,
                        EGL10.EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
                        EGL10.EGL_NONE
                };
                EGLConfig[] configs = new EGLConfig[1];
                int[] num = new int[1];
                if (!egl.eglChooseConfig(display, configSpec, configs, 1, num) || num[0] <= 0) {
                    android.util.Log.w("FluidiaGL", "Wallpaper ES3 EGL config unavailable, falling back to ES2 bit");
                    configSpec[9] = EGL_OPENGL_ES2_BIT;
                    if (!egl.eglChooseConfig(display, configSpec, configs, 1, num) || num[0] <= 0) {
                        android.util.Log.e("FluidiaGL", "Wallpaper eglChooseConfig failed: 0x" + Integer.toHexString(egl.eglGetError()));
                        return;
                    }
                }
                EGLConfig eglConfig = configs[0];
                EGLContext context = egl.eglCreateContext(display, eglConfig, EGL10.EGL_NO_CONTEXT,
                        new int[]{EGL_CONTEXT_CLIENT_VERSION, 3, EGL10.EGL_NONE});
                if (context == null || context == EGL10.EGL_NO_CONTEXT) {
                    android.util.Log.e("FluidiaGL", "Wallpaper eglCreateContext (ES3) failed: 0x" + Integer.toHexString(egl.eglGetError()));
                    egl.eglTerminate(display);
                    return;
                }
                EGLSurface surface = egl.eglCreateWindowSurface(display, eglConfig, holder, null);
                if (surface == null || surface == EGL10.EGL_NO_SURFACE) {
                    android.util.Log.e("FluidiaGL", "Wallpaper eglCreateWindowSurface failed: 0x" + Integer.toHexString(egl.eglGetError()));
                    egl.eglDestroyContext(display, context);
                    egl.eglTerminate(display);
                    return;
                }
                if (!egl.eglMakeCurrent(display, surface, surface, context)) {
                    android.util.Log.e("FluidiaGL", "Wallpaper eglMakeCurrent failed: 0x" + Integer.toHexString(egl.eglGetError()));
                    egl.eglDestroySurface(display, surface);
                    egl.eglDestroyContext(display, context);
                    egl.eglTerminate(display);
                    return;
                }

                renderer.onSurfaceCreated(null, eglConfig);
                int fw = holder.getSurfaceFrame().width();
                int fh = holder.getSurfaceFrame().height();
                if (fw > 1 && fh > 1) {
                    width = fw;
                    height = fh;
                    renderer.onSurfaceChanged(null, width, height);
                    sizeChanged = false;
                }

                while (running) {
                    if (paused) {
                        synchronized (this) {
                            try { wait(200); } catch (InterruptedException ignored) {}
                        }
                        continue;
                    }
                    if (sizeChanged && width > 1 && height > 1) {
                        sizeChanged = false;
                        renderer.onSurfaceChanged(null, width, height);
                    }
                    renderer.onDrawFrame(null);
                    if (!egl.eglSwapBuffers(display, surface)) {
                        int swapErr = egl.eglGetError();
                        android.util.Log.e("FluidiaGL", "Wallpaper eglSwapBuffers error: 0x" + Integer.toHexString(swapErr));
                    }
                }

                renderer.release();
                egl.eglMakeCurrent(display, EGL10.EGL_NO_SURFACE, EGL10.EGL_NO_SURFACE, EGL10.EGL_NO_CONTEXT);
                egl.eglDestroySurface(display, surface);
                egl.eglDestroyContext(display, context);
                egl.eglTerminate(display);
            }
        }
    }
}
