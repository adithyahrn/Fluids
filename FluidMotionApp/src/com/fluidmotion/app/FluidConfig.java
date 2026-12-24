package com.fluidmotion.app;

import org.json.JSONException;
import org.json.JSONObject;

public class FluidConfig {
    // Simulation modes
    public static final int SIM_FLUID_ONLY = 0;
    public static final int SIM_PARTICLES_ONLY = 1;
    public static final int SIM_HYBRID = 2;

    // Touch modes
    public static final int TOUCH_SWIRL = 0;
    public static final int TOUCH_DYE = 1;
    public static final int TOUCH_ATTRACT = 2;
    public static final int TOUCH_REPEL = 3;
    public static final int TOUCH_VORTEX = 4;
    public static final int TOUCH_WALL = 5;
    public static final int TOUCH_ERASE = 6;
    public static final int TOUCH_PLACE_OBJECT = 7;

    // Wall drawing tools
    public static final int WALL_FREEHAND = 0;
    public static final int WALL_LINE = 1;
    public static final int WALL_CIRCLE = 2;
    public static final int WALL_RECT = 3;

    // Wall visual styles
    public static final int WALL_STYLE_BEVEL = 0;
    public static final int WALL_STYLE_NEON = 1;
    public static final int WALL_STYLE_GLASS = 2;

    // Fluid color modes
    public static final int COLOR_SINGLE = 0;
    public static final int COLOR_DUAL = 1;
    public static final int COLOR_TRI = 2;
    public static final int COLOR_RAINBOW = 3;
    public static final int COLOR_SPEED = 4;

    // Blend modes
    public static final int BLEND_ADDITIVE = 0;
    public static final int BLEND_NORMAL = 1;
    public static final int BLEND_SCREEN = 2;

    // Particle color modes
    public static final int PCOLOR_OBJECT = 0;
    public static final int PCOLOR_FLUID = 1;
    public static final int PCOLOR_VELOCITY = 2;
    public static final int PCOLOR_RAINBOW = 3;

    // Particle shapes
    public static final int PSHAPE_DOT = 0;
    public static final int PSHAPE_STREAK = 1;
    public static final int PSHAPE_BUBBLE = 2;
    public static final int PSHAPE_DIAMOND = 3;
    public static final int PSHAPE_STAR = 4;
    public static final int PSHAPE_TRIANGLE = 5;

    // Symmetry modes
    public static final int SYM_NONE = 0;
    public static final int SYM_X = 1;
    public static final int SYM_Y = 2;
    public static final int SYM_QUAD = 3;
    public static final int SYM_KALEIDO = 4;

    // ---- Simulation Mode ----
    public int simMode = SIM_HYBRID;

    // ---- Colors ----
    public int bgColor = 0xFF04050B;
    public int bgColor2 = 0xFF0B0F20;
    public boolean bgGradientEnabled = true;

    public int fluidColor1 = 0xFF00D4E6;
    public int fluidColor2 = 0xFF9333EA;
    public int fluidColor3 = 0xFFE11D74;
    public int fluidColorMode = COLOR_TRI;
    public int blendMode = BLEND_ADDITIVE;

    public int particleColor = 0xFF67E8F9;
    public int particleColorMode = PCOLOR_FLUID;
    public int wallColor = 0xFF38BDF8;
    public int fieldColor = 0xFFFFFFFF;

    // ---- Opacity & Brightness ----
    public float brightness = 0.55f;           // Master fluid brightness (0.1..1.5)
    public float particleBrightness = 0.68f;   // Particle brightness (0.1..1.5)
    public float fluidOpacity = 0.88f;
    public float particleOpacity = 0.58f;
    public float wallOpacity = 0.90f;
    public float fieldOpacity = 0.80f;
    public float uiOpacity = 0.90f;

    // ---- Fluid Physics ----
    public float velocityDissipation = 0.982f;
    public float dyeDissipation = 0.970f;
    public float vorticity = 28.0f;
    public float pressure = 0.80f;
    public int pressureIterations = 20;
    public float diffusion = 0.10f;
    public float gravityX = 0.0f;
    public float gravityY = 0.0f;
    public float buoyancy = 0.20f;
    public float turbulence = 0.28f;
    public float turbulenceScale = 2.6f;
    public float timeScale = 1.0f;
    public int simResolution = 1;              // 0=96, 1=144, 2=192, 3=256
    public boolean paused = false;

    // ---- Touch & Motion ----
    public int touchMode = TOUCH_SWIRL;
    public int placeFieldType = FieldObject.TYPE_EMITTER;
    public float brushRadius = 0.0075f;
    public float forceStrength = 6.0f;
    public float dyeIntensity = 0.52f;
    public boolean tiltEnabled = false;
    public float tiltSensitivity = 1.0f;
    public boolean shakeBurstEnabled = true;
    public boolean autoMotion = false;         // Touch-only by default
    public float autoMotionIntensity = 0.55f;
    public float autoMotionSpeed = 0.85f;

    // ---- Walls & Obstacles ----
    public int wallTool = WALL_FREEHAND;
    public int wallStyle = WALL_STYLE_NEON;

    // ---- Particles ----
    public boolean particlesEnabled = true;
    public int particleCount = 1800;
    public float particleSize = 3.8f;
    public int particleShape = PSHAPE_STREAK;
    public float particleDrag = 0.962f;
    public float particleFluidCoupling = 1.10f;
    public float particleGravity = 0.0f;
    public float particleGlow = 0.34f;
    public float particleTrail = 0.55f;        // Trail persistence for Particles Only mode
    public float particleBounce = 0.62f;       // Wall bounce restitution (0.1..0.98)
    public float particleTouchForce = 4.5f;    // Direct particle touch push/pull force

    // ---- Fun Elements ----
    public boolean funRain = false;            // Falling drops/meteors hitting walls
    public boolean funFireworks = false;       // Tap bursts sparkling fireworks
    public boolean funPulse = false;           // Rhythmic gentle radial wave pulse

    // ---- Visual FX ----
    public float bloomIntensity = 0.25f;
    public boolean shadingEnabled = true;
    public float shadingStrength = 0.70f;
    public float edgeContrast = 1.15f;
    public int symmetryMode = SYM_NONE;
    public boolean showFieldIcons = true;
    public boolean hapticsEnabled = true;

    // ---- Audio Reactivity ----
    public boolean audioEnabled = false;
    public float audioSensitivity = 1.25f;
    public boolean audioAffectsDye = true;
    public boolean audioAffectsForce = true;
    public boolean audioAffectsParticles = true;
    public boolean audioAffectsGlow = true;

    public int getGridSize() {
        switch (simResolution) {
            case 0: return 96;
            case 2: return 192;
            case 3: return 256;
            default: return 144;
        }
    }

    public boolean renderFluid() {
        return simMode != SIM_PARTICLES_ONLY;
    }

    public boolean renderParticles() {
        if (simMode == SIM_PARTICLES_ONLY) return true;
        if (simMode == SIM_FLUID_ONLY) return false;
        return particlesEnabled;
    }

    public FluidConfig copy() {
        return fromJson(toJson());
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("simMode", simMode);
            o.put("bgColor", bgColor);
            o.put("bgColor2", bgColor2);
            o.put("bgGradientEnabled", bgGradientEnabled);
            o.put("fluidColor1", fluidColor1);
            o.put("fluidColor2", fluidColor2);
            o.put("fluidColor3", fluidColor3);
            o.put("fluidColorMode", fluidColorMode);
            o.put("blendMode", blendMode);
            o.put("particleColor", particleColor);
            o.put("particleColorMode", particleColorMode);
            o.put("wallColor", wallColor);
            o.put("fieldColor", fieldColor);

            o.put("brightness", brightness);
            o.put("particleBrightness", particleBrightness);
            o.put("fluidOpacity", fluidOpacity);
            o.put("particleOpacity", particleOpacity);
            o.put("wallOpacity", wallOpacity);
            o.put("fieldOpacity", fieldOpacity);
            o.put("uiOpacity", uiOpacity);

            o.put("velocityDissipation", velocityDissipation);
            o.put("dyeDissipation", dyeDissipation);
            o.put("vorticity", vorticity);
            o.put("pressure", pressure);
            o.put("pressureIterations", pressureIterations);
            o.put("diffusion", diffusion);
            o.put("gravityX", gravityX);
            o.put("gravityY", gravityY);
            o.put("buoyancy", buoyancy);
            o.put("turbulence", turbulence);
            o.put("turbulenceScale", turbulenceScale);
            o.put("timeScale", timeScale);
            o.put("simResolution", simResolution);
            o.put("paused", paused);

            o.put("touchMode", touchMode);
            o.put("placeFieldType", placeFieldType);
            o.put("brushRadius", brushRadius);
            o.put("forceStrength", forceStrength);
            o.put("dyeIntensity", dyeIntensity);
            o.put("tiltEnabled", tiltEnabled);
            o.put("tiltSensitivity", tiltSensitivity);
            o.put("shakeBurstEnabled", shakeBurstEnabled);
            o.put("autoMotion", autoMotion);
            o.put("autoMotionIntensity", autoMotionIntensity);
            o.put("autoMotionSpeed", autoMotionSpeed);

            o.put("wallTool", wallTool);
            o.put("wallStyle", wallStyle);

            o.put("particlesEnabled", particlesEnabled);
            o.put("particleCount", particleCount);
            o.put("particleSize", particleSize);
            o.put("particleShape", particleShape);
            o.put("particleDrag", particleDrag);
            o.put("particleFluidCoupling", particleFluidCoupling);
            o.put("particleGravity", particleGravity);
            o.put("particleGlow", particleGlow);
            o.put("particleTrail", particleTrail);
            o.put("particleBounce", particleBounce);
            o.put("particleTouchForce", particleTouchForce);

            o.put("funRain", funRain);
            o.put("funFireworks", funFireworks);
            o.put("funPulse", funPulse);

            o.put("bloomIntensity", bloomIntensity);
            o.put("shadingEnabled", shadingEnabled);
            o.put("shadingStrength", shadingStrength);
            o.put("edgeContrast", edgeContrast);
            o.put("symmetryMode", symmetryMode);
            o.put("showFieldIcons", showFieldIcons);
            o.put("hapticsEnabled", hapticsEnabled);

            o.put("audioEnabled", audioEnabled);
            o.put("audioSensitivity", audioSensitivity);
            o.put("audioAffectsDye", audioAffectsDye);
            o.put("audioAffectsForce", audioAffectsForce);
            o.put("audioAffectsParticles", audioAffectsParticles);
            o.put("audioAffectsGlow", audioAffectsGlow);
        } catch (JSONException ignored) {}
        return o;
    }

    public static FluidConfig fromJson(JSONObject o) {
        FluidConfig c = new FluidConfig();
        if (o == null) return c;
        c.simMode = o.optInt("simMode", c.simMode);
        c.bgColor = o.optInt("bgColor", c.bgColor);
        c.bgColor2 = o.optInt("bgColor2", c.bgColor2);
        c.bgGradientEnabled = o.optBoolean("bgGradientEnabled", c.bgGradientEnabled);
        c.fluidColor1 = o.optInt("fluidColor1", c.fluidColor1);
        c.fluidColor2 = o.optInt("fluidColor2", c.fluidColor2);
        c.fluidColor3 = o.optInt("fluidColor3", c.fluidColor3);
        c.fluidColorMode = o.optInt("fluidColorMode", c.fluidColorMode);
        c.blendMode = o.optInt("blendMode", c.blendMode);
        c.particleColor = o.optInt("particleColor", c.particleColor);
        c.particleColorMode = o.optInt("particleColorMode", c.particleColorMode);
        c.wallColor = o.optInt("wallColor", c.wallColor);
        c.fieldColor = o.optInt("fieldColor", c.fieldColor);

        c.brightness = (float) o.optDouble("brightness", c.brightness);
        c.particleBrightness = (float) o.optDouble("particleBrightness", c.particleBrightness);
        c.fluidOpacity = (float) o.optDouble("fluidOpacity", c.fluidOpacity);
        c.particleOpacity = (float) o.optDouble("particleOpacity", c.particleOpacity);
        c.wallOpacity = (float) o.optDouble("wallOpacity", c.wallOpacity);
        c.fieldOpacity = (float) o.optDouble("fieldOpacity", c.fieldOpacity);
        c.uiOpacity = (float) o.optDouble("uiOpacity", c.uiOpacity);

        c.velocityDissipation = (float) o.optDouble("velocityDissipation", c.velocityDissipation);
        c.dyeDissipation = (float) o.optDouble("dyeDissipation", c.dyeDissipation);
        c.vorticity = (float) o.optDouble("vorticity", c.vorticity);
        c.pressure = (float) o.optDouble("pressure", c.pressure);
        c.pressureIterations = o.optInt("pressureIterations", c.pressureIterations);
        c.diffusion = (float) o.optDouble("diffusion", c.diffusion);
        c.gravityX = (float) o.optDouble("gravityX", c.gravityX);
        c.gravityY = (float) o.optDouble("gravityY", c.gravityY);
        c.buoyancy = (float) o.optDouble("buoyancy", c.buoyancy);
        c.turbulence = (float) o.optDouble("turbulence", c.turbulence);
        c.turbulenceScale = (float) o.optDouble("turbulenceScale", c.turbulenceScale);
        c.timeScale = (float) o.optDouble("timeScale", c.timeScale);
        c.simResolution = o.optInt("simResolution", c.simResolution);
        c.paused = o.optBoolean("paused", c.paused);

        c.touchMode = o.optInt("touchMode", c.touchMode);
        c.placeFieldType = o.optInt("placeFieldType", c.placeFieldType);
        c.brushRadius = (float) o.optDouble("brushRadius", c.brushRadius);
        c.forceStrength = (float) o.optDouble("forceStrength", c.forceStrength);
        c.dyeIntensity = (float) o.optDouble("dyeIntensity", c.dyeIntensity);
        c.tiltEnabled = o.optBoolean("tiltEnabled", c.tiltEnabled);
        c.tiltSensitivity = (float) o.optDouble("tiltSensitivity", c.tiltSensitivity);
        c.shakeBurstEnabled = o.optBoolean("shakeBurstEnabled", c.shakeBurstEnabled);
        c.autoMotion = o.optBoolean("autoMotion", c.autoMotion);
        c.autoMotionIntensity = (float) o.optDouble("autoMotionIntensity", c.autoMotionIntensity);
        c.autoMotionSpeed = (float) o.optDouble("autoMotionSpeed", c.autoMotionSpeed);

        c.wallTool = o.optInt("wallTool", c.wallTool);
        c.wallStyle = o.optInt("wallStyle", c.wallStyle);

        c.particlesEnabled = o.optBoolean("particlesEnabled", c.particlesEnabled);
        c.particleCount = o.optInt("particleCount", c.particleCount);
        c.particleSize = (float) o.optDouble("particleSize", c.particleSize);
        c.particleShape = o.optInt("particleShape", c.particleShape);
        c.particleDrag = (float) o.optDouble("particleDrag", c.particleDrag);
        c.particleFluidCoupling = (float) o.optDouble("particleFluidCoupling", c.particleFluidCoupling);
        c.particleGravity = (float) o.optDouble("particleGravity", c.particleGravity);
        c.particleGlow = (float) o.optDouble("particleGlow", c.particleGlow);
        c.particleTrail = (float) o.optDouble("particleTrail", c.particleTrail);
        c.particleBounce = (float) o.optDouble("particleBounce", c.particleBounce);
        c.particleTouchForce = (float) o.optDouble("particleTouchForce", c.particleTouchForce);

        c.funRain = o.optBoolean("funRain", c.funRain);
        c.funFireworks = o.optBoolean("funFireworks", c.funFireworks);
        c.funPulse = o.optBoolean("funPulse", c.funPulse);

        c.bloomIntensity = (float) o.optDouble("bloomIntensity", c.bloomIntensity);
        c.shadingEnabled = o.optBoolean("shadingEnabled", c.shadingEnabled);
        c.shadingStrength = (float) o.optDouble("shadingStrength", c.shadingStrength);
        c.edgeContrast = (float) o.optDouble("edgeContrast", c.edgeContrast);
        c.symmetryMode = o.optInt("symmetryMode", c.symmetryMode);
        c.showFieldIcons = o.optBoolean("showFieldIcons", c.showFieldIcons);
        c.hapticsEnabled = o.optBoolean("hapticsEnabled", c.hapticsEnabled);

        c.audioEnabled = o.optBoolean("audioEnabled", c.audioEnabled);
        c.audioSensitivity = (float) o.optDouble("audioSensitivity", c.audioSensitivity);
        c.audioAffectsDye = o.optBoolean("audioAffectsDye", c.audioAffectsDye);
        c.audioAffectsForce = o.optBoolean("audioAffectsForce", c.audioAffectsForce);
        c.audioAffectsParticles = o.optBoolean("audioAffectsParticles", c.audioAffectsParticles);
        c.audioAffectsGlow = o.optBoolean("audioAffectsGlow", c.audioAffectsGlow);
        return c;
    }
}
