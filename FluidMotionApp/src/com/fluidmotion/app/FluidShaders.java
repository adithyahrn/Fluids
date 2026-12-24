package com.fluidmotion.app;

public class FluidShaders {

    public static final String BASE_VERT =
            "#version 300 es\n" +
            "precision highp float;\n" +
            "layout(location = 0) in vec2 aPos;\n" +
            "out vec2 vUv;\n" +
            "out vec2 vL;\n" +
            "out vec2 vR;\n" +
            "out vec2 vT;\n" +
            "out vec2 vB;\n" +
            "uniform vec2 uTexelSize;\n" +
            "void main() {\n" +
            "    vUv = aPos * 0.5 + 0.5;\n" +
            "    vL = vUv - vec2(uTexelSize.x, 0.0);\n" +
            "    vR = vUv + vec2(uTexelSize.x, 0.0);\n" +
            "    vT = vUv + vec2(0.0, uTexelSize.y);\n" +
            "    vB = vUv - vec2(0.0, uTexelSize.y);\n" +
            "    gl_Position = vec4(aPos, 0.0, 1.0);\n" +
            "}\n";

    public static final String COPY_FRAG =
            "#version 300 es\n" +
            "precision highp float;\n" +
            "in vec2 vUv;\n" +
            "out vec4 fragColor;\n" +
            "uniform sampler2D uTexture;\n" +
            "uniform float uValue;\n" +
            "void main() {\n" +
            "    fragColor = uValue * texture(uTexture, vUv);\n" +
            "}\n";

    public static final String SPLAT_FRAG =
            "#version 300 es\n" +
            "precision highp float;\n" +
            "in vec2 vUv;\n" +
            "out vec4 fragColor;\n" +
            "uniform sampler2D uTarget;\n" +
            "uniform sampler2D uObstacle;\n" +
            "uniform float uAspectRatio;\n" +
            "uniform vec3 uColor;\n" +
            "uniform vec2 uPoint;\n" +
            "uniform float uRadius;\n" +
            "uniform int uMode;\n" + // 0=normal splat, 1=radial attract/repel, 2=vortex swirl
            "uniform float uStrength;\n" +
            "uniform int uSymmetry;\n" + // 0=none,1=X,2=Y,3=Quad,4=Kaleido6
            "\n" +
            "vec2 rot2(vec2 p, float a) {\n" +
            "    float c = cos(a), s = sin(a);\n" +
            "    return vec2(c * p.x - s * p.y, s * p.x + c * p.y);\n" +
            "}\n" +
            "\n" +
            "vec3 evalSplat(vec2 uv, vec2 pt, vec3 val, float signX, float signY) {\n" +
            "    vec2 p = uv - pt;\n" +
            "    p.x *= uAspectRatio;\n" +
            "    float r2 = dot(p, p);\n" +
            "    float splat = exp(-r2 / max(uRadius, 0.0001));\n" +
            "    if (uMode == 0) {\n" +
            "        return splat * vec3(val.x * signX, val.y * signY, val.z);\n" +
            "    } else if (uMode == 1) {\n" +
            "        float d = sqrt(r2 + 0.0004);\n" +
            "        vec2 dir = p / d;\n" +
            "        return vec3(dir * uStrength * splat, 0.0);\n" +
            "    } else {\n" +
            "        float d = sqrt(r2 + 0.0004);\n" +
            "        vec2 tang = vec2(-p.y, p.x) / d;\n" +
            "        return vec3(tang * uStrength * splat, 0.0);\n" +
            "    }\n" +
            "}\n" +
            "\n" +
            "void main() {\n" +
            "    vec4 base = texture(uTarget, vUv);\n" +
            "    float obs = texture(uObstacle, vUv).r;\n" +
            "    if (obs > 0.5) {\n" +
            "        fragColor = vec4(0.0, 0.0, 0.0, 1.0);\n" +
            "        return;\n" +
            "    }\n" +
            "    vec3 add = evalSplat(vUv, uPoint, uColor, 1.0, 1.0);\n" +
            "    if (uSymmetry == 1 || uSymmetry == 3) {\n" +
            "        add += evalSplat(vUv, vec2(1.0 - uPoint.x, uPoint.y), uColor, -1.0, 1.0);\n" +
            "    }\n" +
            "    if (uSymmetry == 2 || uSymmetry == 3) {\n" +
            "        add += evalSplat(vUv, vec2(uPoint.x, 1.0 - uPoint.y), uColor, 1.0, -1.0);\n" +
            "    }\n" +
            "    if (uSymmetry == 3) {\n" +
            "        add += evalSplat(vUv, vec2(1.0 - uPoint.x, 1.0 - uPoint.y), uColor, -1.0, -1.0);\n" +
            "    }\n" +
            "    if (uSymmetry == 4) {\n" +
            "        vec2 center = vec2(0.5);\n" +
            "        vec2 rel = uPoint - center;\n" +
            "        rel.x *= uAspectRatio;\n" +
            "        for (int i = 1; i < 6; i++) {\n" +
            "            float a = float(i) * 1.04719755;\n" +
            "            vec2 r = rot2(rel, a);\n" +
            "            vec2 pt = vec2(r.x / uAspectRatio, r.y) + center;\n" +
            "            vec2 rv = rot2(uColor.xy, a);\n" +
            "            vec3 cval = (uMode == 0) ? vec3(rv, uColor.z) : uColor;\n" +
            "            add += evalSplat(vUv, pt, cval, 1.0, 1.0);\n" +
            "        }\n" +
            "    }\n" +
            "    fragColor = vec4(base.xyz + add, 1.0);\n" +
            "}\n";

    // Continuous velocity forces: gravity, buoyancy, curl turbulence, and placeable field objects
    public static final String FORCES_FRAG =
            "#version 300 es\n" +
            "precision highp float;\n" +
            "in vec2 vUv;\n" +
            "out vec4 fragColor;\n" +
            "uniform sampler2D uVelocity;\n" +
            "uniform sampler2D uDye;\n" +
            "uniform sampler2D uObstacle;\n" +
            "uniform float uDt;\n" +
            "uniform float uTime;\n" +
            "uniform float uAspectRatio;\n" +
            "uniform vec2 uGravity;\n" +
            "uniform float uBuoyancy;\n" +
            "uniform float uTurbulence;\n" +
            "uniform float uTurbScale;\n" +
            "uniform int uFieldCount;\n" +
            "uniform vec4 uFieldPos[16];\n" +   // x, y, angle, radius
            "uniform vec4 uFieldParam[16];\n" + // type, strength, unused, unused
            "\n" +
            "vec2 curlNoise(vec2 p, float t) {\n" +
            "    float e = 0.08;\n" +
            "    float n1 = sin(p.x * 1.7 + t * 0.9) * cos(p.y * 1.3 - t * 0.7)\n" +
            "             + 0.5 * sin(p.x * 3.1 - p.y * 2.4 + t * 1.3);\n" +
            "    float n2 = sin((p.x + e) * 1.7 + t * 0.9) * cos(p.y * 1.3 - t * 0.7)\n" +
            "             + 0.5 * sin((p.x + e) * 3.1 - p.y * 2.4 + t * 1.3);\n" +
            "    float n3 = sin(p.x * 1.7 + t * 0.9) * cos((p.y + e) * 1.3 - t * 0.7)\n" +
            "             + 0.5 * sin(p.x * 3.1 - (p.y + e) * 2.4 + t * 1.3);\n" +
            "    return vec2((n3 - n1) / e, -(n2 - n1) / e);\n" +
            "}\n" +
            "\n" +
            "void main() {\n" +
            "    float obs = texture(uObstacle, vUv).r;\n" +
            "    if (obs > 0.5) {\n" +
            "        fragColor = vec4(0.0, 0.0, 0.0, 1.0);\n" +
            "        return;\n" +
            "    }\n" +
            "    vec2 vel = texture(uVelocity, vUv).xy;\n" +
            "    vec3 dye = texture(uDye, vUv).rgb;\n" +
            "    float lum = dot(dye, vec3(0.299, 0.587, 0.114));\n" +
            "\n" +
            "    // Gravity + buoyancy (dense dye rises when buoyancy > 0)\n" +
            "    vel += uGravity * uDt * 80.0;\n" +
            "    vel.y += uBuoyancy * lum * uDt * 110.0;\n" +
            "\n" +
            "    // Smooth curl-noise ambient turbulence\n" +
            "    if (uTurbulence > 0.001) {\n" +
            "        vec2 np = vec2(vUv.x * uAspectRatio, vUv.y) * uTurbScale;\n" +
            "        vel += curlNoise(np, uTime) * uTurbulence * uDt * 24.0;\n" +
            "    }\n" +
            "\n" +
            "    // Placeable interactive field objects\n" +
            "    for (int i = 0; i < 16; i++) {\n" +
            "        if (i >= uFieldCount) break;\n" +
            "        vec4 fp = uFieldPos[i];\n" +
            "        vec4 fr = uFieldParam[i];\n" +
            "        int type = int(fr.x + 0.5);\n" +
            "        float strength = fr.y;\n" +
            "        float radius = max(fp.w, 0.015);\n" +
            "        vec2 diff = vUv - fp.xy;\n" +
            "        diff.x *= uAspectRatio;\n" +
            "        float d = length(diff);\n" +
            "        float falloff = exp(-(d * d) / (radius * radius * 0.75));\n" +
            "        if (falloff < 0.002) continue;\n" +
            "        vec2 dir = diff / max(d, 0.002);\n" +
            "        vec2 fwd = vec2(cos(fp.z), sin(fp.z));\n" +
            "        if (type == 0) {\n" + // Emitter
            "            vel += fwd * strength * falloff * uDt * 260.0;\n" +
            "        } else if (type == 1) {\n" + // Fan
            "            vel += fwd * strength * falloff * uDt * 340.0;\n" +
            "        } else if (type == 2) {\n" + // Vortex CW
            "            vel += vec2(dir.y, -dir.x) * strength * falloff * uDt * 240.0;\n" +
            "        } else if (type == 3) {\n" + // Vortex CCW
            "            vel += vec2(-dir.y, dir.x) * strength * falloff * uDt * 240.0;\n" +
            "        } else if (type == 4) {\n" + // Attractor
            "            vel -= dir * strength * falloff * uDt * 220.0;\n" +
            "        } else if (type == 5) {\n" + // Repulsor
            "            vel += dir * strength * falloff * uDt * 220.0;\n" +
            "        } else if (type == 6) {\n" + // Black Hole (strong pull + swirling accretion disk)
            "            float tight = exp(-(d * d) / (radius * radius * 0.45));\n" +
            "            vel += (-dir * 1.45 + vec2(dir.y, -dir.x) * 1.35) * strength * (falloff * 0.7 + tight * 0.9) * uDt * 250.0;\n" +
            "        }\n" +
            "    }\n" +
            "\n" +
            "    // Soft clamp to keep solver ultra-stable\n" +
            "    float spd = length(vel);\n" +
            "    if (spd > 1200.0) vel *= 1200.0 / spd;\n" +
            "    fragColor = vec4(vel, 0.0, 1.0);\n" +
            "}\n";

    // Continuous dye injection from Emitter field objects
    public static final String EMITTER_DYE_FRAG =
            "#version 300 es\n" +
            "precision highp float;\n" +
            "in vec2 vUv;\n" +
            "out vec4 fragColor;\n" +
            "uniform sampler2D uDye;\n" +
            "uniform sampler2D uObstacle;\n" +
            "uniform float uAspectRatio;\n" +
            "uniform float uDt;\n" +
            "uniform float uIntensity;\n" +
            "uniform int uFieldCount;\n" +
            "uniform vec4 uFieldPos[16];\n" +
            "uniform vec4 uFieldColor[16];\n" + // rgb, strength
            "void main() {\n" +
            "    vec4 base = texture(uDye, vUv);\n" +
            "    if (texture(uObstacle, vUv).r > 0.5) {\n" +
            "        fragColor = vec4(0.0, 0.0, 0.0, 1.0);\n" +
            "        return;\n" +
            "    }\n" +
            "    vec3 add = vec3(0.0);\n" +
            "    for (int i = 0; i < 16; i++) {\n" +
            "        if (i >= uFieldCount) break;\n" +
            "        vec4 fp = uFieldPos[i];\n" +
            "        vec4 fc = uFieldColor[i];\n" +
            "        float r = max(fp.w, 0.01);\n" +
            "        vec2 d = vUv - fp.xy;\n" +
            "        d.x *= uAspectRatio;\n" +
            "        float g = exp(-dot(d, d) / (r * r * 0.28));\n" +
            "        add += fc.rgb * fc.w * g * uDt * uIntensity * 0.75;\n" +
            "    }\n" +
            "    fragColor = vec4(min(base.rgb + add, vec3(2.2)), 1.0);\n" +
            "}\n";

    public static final String CURL_FRAG =
            "#version 300 es\n" +
            "precision highp float;\n" +
            "in vec2 vUv;\n" +
            "in vec2 vL;\n" +
            "in vec2 vR;\n" +
            "in vec2 vT;\n" +
            "in vec2 vB;\n" +
            "out vec4 fragColor;\n" +
            "uniform sampler2D uVelocity;\n" +
            "void main() {\n" +
            "    float L = texture(uVelocity, vL).y;\n" +
            "    float R = texture(uVelocity, vR).y;\n" +
            "    float T = texture(uVelocity, vT).x;\n" +
            "    float B = texture(uVelocity, vB).x;\n" +
            "    float vorticity = R - L - T + B;\n" +
            "    fragColor = vec4(0.5 * vorticity, 0.0, 0.0, 1.0);\n" +
            "}\n";

    public static final String VORTICITY_FRAG =
            "#version 300 es\n" +
            "precision highp float;\n" +
            "in vec2 vUv;\n" +
            "in vec2 vL;\n" +
            "in vec2 vR;\n" +
            "in vec2 vT;\n" +
            "in vec2 vB;\n" +
            "out vec4 fragColor;\n" +
            "uniform sampler2D uVelocity;\n" +
            "uniform sampler2D uCurl;\n" +
            "uniform sampler2D uObstacle;\n" +
            "uniform float uCurlStrength;\n" +
            "uniform float uDt;\n" +
            "void main() {\n" +
            "    if (texture(uObstacle, vUv).r > 0.5) {\n" +
            "        fragColor = vec4(0.0, 0.0, 0.0, 1.0);\n" +
            "        return;\n" +
            "    }\n" +
            "    float L = texture(uCurl, vL).x;\n" +
            "    float R = texture(uCurl, vR).x;\n" +
            "    float T = texture(uCurl, vT).x;\n" +
            "    float B = texture(uCurl, vB).x;\n" +
            "    float C = texture(uCurl, vUv).x;\n" +
            "    vec2 force = 0.5 * vec2(abs(T) - abs(B), abs(R) - abs(L));\n" +
            "    force /= length(force) + 0.0001;\n" +
            "    force *= uCurlStrength * C;\n" +
            "    force.y *= -1.0;\n" +
            "    vec2 vel = texture(uVelocity, vUv).xy;\n" +
            "    vel += force * uDt;\n" +
            "    vel = clamp(vel, vec2(-1000.0), vec2(1000.0));\n" +
            "    fragColor = vec4(vel, 0.0, 1.0);\n" +
            "}\n";

    public static final String DIVERGENCE_FRAG =
            "#version 300 es\n" +
            "precision highp float;\n" +
            "in vec2 vUv;\n" +
            "in vec2 vL;\n" +
            "in vec2 vR;\n" +
            "in vec2 vT;\n" +
            "in vec2 vB;\n" +
            "out vec4 fragColor;\n" +
            "uniform sampler2D uVelocity;\n" +
            "uniform sampler2D uObstacle;\n" +
            "void main() {\n" +
            "    float L = texture(uVelocity, vL).x;\n" +
            "    float R = texture(uVelocity, vR).x;\n" +
            "    float T = texture(uVelocity, vT).y;\n" +
            "    float B = texture(uVelocity, vB).y;\n" +
            "    vec2 C = texture(uVelocity, vUv).xy;\n" +
            "    if (vL.x < 0.0 || texture(uObstacle, vL).r > 0.5) L = -C.x;\n" +
            "    if (vR.x > 1.0 || texture(uObstacle, vR).r > 0.5) R = -C.x;\n" +
            "    if (vT.y > 1.0 || texture(uObstacle, vT).r > 0.5) T = -C.y;\n" +
            "    if (vB.y < 0.0 || texture(uObstacle, vB).r > 0.5) B = -C.y;\n" +
            "    float div = 0.5 * (R - L + T - B);\n" +
            "    fragColor = vec4(div, 0.0, 0.0, 1.0);\n" +
            "}\n";

    public static final String PRESSURE_FRAG =
            "#version 300 es\n" +
            "precision highp float;\n" +
            "in vec2 vUv;\n" +
            "in vec2 vL;\n" +
            "in vec2 vR;\n" +
            "in vec2 vT;\n" +
            "in vec2 vB;\n" +
            "out vec4 fragColor;\n" +
            "uniform sampler2D uPressure;\n" +
            "uniform sampler2D uDivergence;\n" +
            "uniform sampler2D uObstacle;\n" +
            "void main() {\n" +
            "    float C = texture(uPressure, vUv).x;\n" +
            "    float L = (texture(uObstacle, vL).r > 0.5) ? C : texture(uPressure, vL).x;\n" +
            "    float R = (texture(uObstacle, vR).r > 0.5) ? C : texture(uPressure, vR).x;\n" +
            "    float T = (texture(uObstacle, vT).r > 0.5) ? C : texture(uPressure, vT).x;\n" +
            "    float B = (texture(uObstacle, vB).r > 0.5) ? C : texture(uPressure, vB).x;\n" +
            "    float div = texture(uDivergence, vUv).x;\n" +
            "    float p = (L + R + B + T - div) * 0.25;\n" +
            "    fragColor = vec4(p, 0.0, 0.0, 1.0);\n" +
            "}\n";

    public static final String GRADIENT_SUB_FRAG =
            "#version 300 es\n" +
            "precision highp float;\n" +
            "in vec2 vUv;\n" +
            "in vec2 vL;\n" +
            "in vec2 vR;\n" +
            "in vec2 vT;\n" +
            "in vec2 vB;\n" +
            "out vec4 fragColor;\n" +
            "uniform sampler2D uPressure;\n" +
            "uniform sampler2D uVelocity;\n" +
            "uniform sampler2D uObstacle;\n" +
            "void main() {\n" +
            "    if (texture(uObstacle, vUv).r > 0.5) {\n" +
            "        fragColor = vec4(0.0, 0.0, 0.0, 1.0);\n" +
            "        return;\n" +
            "    }\n" +
            "    float C = texture(uPressure, vUv).x;\n" +
            "    float L = (texture(uObstacle, vL).r > 0.5) ? C : texture(uPressure, vL).x;\n" +
            "    float R = (texture(uObstacle, vR).r > 0.5) ? C : texture(uPressure, vR).x;\n" +
            "    float T = (texture(uObstacle, vT).r > 0.5) ? C : texture(uPressure, vT).x;\n" +
            "    float B = (texture(uObstacle, vB).r > 0.5) ? C : texture(uPressure, vB).x;\n" +
            "    vec2 vel = texture(uVelocity, vUv).xy;\n" +
            "    vel.xy -= vec2(R - L, T - B);\n" +
            "    fragColor = vec4(vel, 0.0, 1.0);\n" +
            "}\n";

    public static final String ADVECTION_FRAG =
            "#version 300 es\n" +
            "precision highp float;\n" +
            "in vec2 vUv;\n" +
            "out vec4 fragColor;\n" +
            "uniform sampler2D uVelocity;\n" +
            "uniform sampler2D uSource;\n" +
            "uniform sampler2D uObstacle;\n" +
            "uniform vec2 uTexelSize;\n" +
            "uniform float uDt;\n" +
            "uniform float uDissipation;\n" +
            "uniform float uDiffusion;\n" +
            "void main() {\n" +
            "    if (texture(uObstacle, vUv).r > 0.5) {\n" +
            "        fragColor = vec4(0.0, 0.0, 0.0, 1.0);\n" +
            "        return;\n" +
            "    }\n" +
            "    vec2 coord = vUv - uDt * texture(uVelocity, vUv).xy * uTexelSize;\n" +
            "    vec4 res = texture(uSource, clamp(coord, vec2(0.001), vec2(0.999)));\n" +
            "    if (uDiffusion > 0.001) {\n" +
            "        vec2 d = uTexelSize * 1.1;\n" +
            "        vec4 blur = 0.25 * (\n" +
            "            texture(uSource, clamp(coord + vec2(d.x, 0.0), vec2(0.001), vec2(0.999))) +\n" +
            "            texture(uSource, clamp(coord - vec2(d.x, 0.0), vec2(0.001), vec2(0.999))) +\n" +
            "            texture(uSource, clamp(coord + vec2(0.0, d.y), vec2(0.001), vec2(0.999))) +\n" +
            "            texture(uSource, clamp(coord - vec2(0.0, d.y), vec2(0.001), vec2(0.999)))\n" +
            "        );\n" +
            "        res = mix(res, blur, uDiffusion * 0.45);\n" +
            "    }\n" +
            "    float decay = clamp(uDissipation, 0.80, 1.0);\n" +
            "    fragColor = res * decay;\n" +
            "    fragColor.a = 1.0;\n" +
            "}\n";

    public static final String BLOOM_PREFILTER_FRAG =
            "#version 300 es\n" +
            "precision highp float;\n" +
            "in vec2 vUv;\n" +
            "out vec4 fragColor;\n" +
            "uniform sampler2D uTexture;\n" +
            "uniform float uThreshold;\n" +
            "void main() {\n" +
            "    vec3 c = texture(uTexture, vUv).rgb;\n" +
            "    float br = max(c.r, max(c.g, c.b));\n" +
            "    float soft = clamp(br - uThreshold + 0.3, 0.0, 0.6);\n" +
            "    soft = soft * soft / 1.2;\n" +
            "    float contrib = max(soft, br - uThreshold) / max(br, 0.0001);\n" +
            "    fragColor = vec4(c * contrib, 1.0);\n" +
            "}\n";

    public static final String BLOOM_BLUR_FRAG =
            "#version 300 es\n" +
            "precision highp float;\n" +
            "in vec2 vUv;\n" +
            "out vec4 fragColor;\n" +
            "uniform sampler2D uTexture;\n" +
            "uniform vec2 uDirection;\n" +
            "void main() {\n" +
            "    vec3 sum = texture(uTexture, vUv).rgb * 0.227027;\n" +
            "    sum += texture(uTexture, vUv + uDirection * 1.384615).rgb * 0.316216;\n" +
            "    sum += texture(uTexture, vUv - uDirection * 1.384615).rgb * 0.316216;\n" +
            "    sum += texture(uTexture, vUv + uDirection * 3.230769).rgb * 0.070270;\n" +
            "    sum += texture(uTexture, vUv - uDirection * 3.230769).rgb * 0.070270;\n" +
            "    fragColor = vec4(sum, 1.0);\n" +
            "}\n";

    public static final String DISPLAY_FRAG =
            "#version 300 es\n" +
            "precision highp float;\n" +
            "in vec2 vUv;\n" +
            "in vec2 vL;\n" +
            "in vec2 vR;\n" +
            "in vec2 vT;\n" +
            "in vec2 vB;\n" +
            "out vec4 fragColor;\n" +
            "uniform sampler2D uDye;\n" +
            "uniform sampler2D uBloom;\n" +
            "uniform sampler2D uObstacle;\n" +
            "uniform sampler2D uVelocity;\n" +
            "uniform vec3 uBgColor;\n" +
            "uniform vec3 uBgColor2;\n" +
            "uniform int uBgGradient;\n" +
            "uniform int uBlendMode;\n" + // 0=Additive, 1=Normal, 2=Screen
            "uniform float uFluidOpacity;\n" +
            "uniform float uBrightness;\n" +
            "uniform int uShowFluid;\n" +
            "uniform float uBloomIntensity;\n" +
            "uniform int uShading;\n" +
            "uniform float uShadingStrength;\n" +
            "uniform float uEdgeContrast;\n" +
            "uniform vec3 uWallColor;\n" +
            "uniform float uWallOpacity;\n" +
            "uniform int uWallStyle;\n" + // 0=Bevel, 1=Neon Glow, 2=Frosted Glass
            "uniform vec2 uTexelSize;\n" +
            "uniform float uAudioGlow;\n" +
            "\n" +
            "void main() {\n" +
            "    vec2 dCenter = vUv - 0.5;\n" +
            "    float gradT = clamp(length(dCenter) * 1.45, 0.0, 1.0);\n" +
            "    vec3 col = (uBgGradient == 1) ? mix(uBgColor2, uBgColor, gradT) : uBgColor;\n" +
            "\n" +
            "    if (uShowFluid == 1) {\n" +
            "        vec3 dye = max(texture(uDye, vUv).rgb, vec3(0.0));\n" +
            "        float lum = max(dye.r, max(dye.g, dye.b));\n" +
            "        if (abs(uEdgeContrast - 1.0) > 0.01) {\n" +
            "            dye = pow(max(dye, vec3(0.0)), vec3(uEdgeContrast));\n" +
            "        }\n" +
            "        float spec = 0.0;\n" +
            "        if (uShading == 1) {\n" +
            "            vec3 lc = texture(uDye, vL).rgb;\n" +
            "            vec3 rc = texture(uDye, vR).rgb;\n" +
            "            vec3 tc = texture(uDye, vT).rgb;\n" +
            "            vec3 bc = texture(uDye, vB).rgb;\n" +
            "            float dx = length(rc) - length(lc);\n" +
            "            float dy = length(tc) - length(bc);\n" +
            "            vec3 normal = normalize(vec3(dx * 2.0 * uShadingStrength, dy * 2.0 * uShadingStrength, 0.11));\n" +
            "            vec3 lightDir = normalize(vec3(0.35, 0.6, 0.85));\n" +
            "            float diffuse = clamp(dot(normal, lightDir) * 0.55 + 0.55, 0.35, 1.10);\n" +
            "            vec3 halfVec = normalize(lightDir + vec3(0.0, 0.0, 1.0));\n" +
            "            spec = pow(max(dot(normal, halfVec), 0.0), 32.0) * smoothstep(0.10, 0.60, lum) * 0.22 * uShadingStrength;\n" +
            "            dye *= diffuse;\n" +
            "        }\n" +
            "        vec3 mapped = (dye / (1.0 + 1.05 * dye)) * uBrightness;\n" +
            "        vec3 specCol = vec3(spec * uBrightness);\n" +
            "        float alpha = clamp(lum * 1.35, 0.0, 1.0) * uFluidOpacity;\n" +
            "        if (uBlendMode == 0) {\n" +
            "            col = col + (mapped + specCol) * uFluidOpacity;\n" +
            "        } else if (uBlendMode == 1) {\n" +
            "            col = mix(col, clamp(mapped + specCol * 0.35, 0.0, 1.0), alpha);\n" +
            "        } else {\n" +
            "            vec3 f = clamp((mapped + specCol * 0.5) * uFluidOpacity, 0.0, 1.0);\n" +
            "            col = 1.0 - (1.0 - col) * (1.0 - f);\n" +
            "        }\n" +
            "        float effBloom = uBloomIntensity * (1.0 + uAudioGlow * 0.5);\n" +
            "        if (effBloom > 0.005) {\n" +
            "            vec3 bloom = texture(uBloom, vUv).rgb;\n" +
            "            bloom = bloom / (1.0 + 0.9 * bloom);\n" +
            "            col += bloom * effBloom * uBrightness * uFluidOpacity * 0.32;\n" +
            "        }\n" +
            "    }\n" +
            "\n" +
            "    // Refined wall, obstacle bumper & custom text rendering\n" +
            "    float obs = texture(uObstacle, vUv).r;\n" +
            "    float ol = texture(uObstacle, vL).r;\n" +
            "    float orr = texture(uObstacle, vR).r;\n" +
            "    float ot = texture(uObstacle, vT).r;\n" +
            "    float ob = texture(uObstacle, vB).r;\n" +
            "    float edge = clamp((abs(orr - ol) + abs(ot - ob)) * 1.15, 0.0, 1.0);\n" +
            "    if (uWallStyle == 1) {\n" + // Neon Glow
            "        float halo = max(max(ol, orr), max(ot, ob));\n" +
            "        if (obs < 0.3 && halo > 0.05) {\n" +
            "            col += uWallColor * halo * 0.45 * uWallOpacity;\n" +
            "        }\n" +
            "        if (obs > 0.06) {\n" +
            "            vec3 inner = uWallColor * 0.22 + uWallColor * edge * 1.25 + vec3(0.45) * pow(edge, 2.0);\n" +
            "            col = mix(col, inner, smoothstep(0.06, 0.50, obs) * uWallOpacity);\n" +
            "        }\n" +
            "    } else if (uWallStyle == 2) {\n" + // Frosted Glass
            "        if (obs > 0.06) {\n" +
            "            float shade = 0.65 + 0.45 * clamp((ot - ob) + (ol - orr) * 0.6, -0.5, 0.8);\n" +
            "            vec3 glass = mix(col * 1.25 + vec3(0.06), uWallColor * shade + vec3(0.28) * edge, 0.48);\n" +
            "            col = mix(col, glass, smoothstep(0.06, 0.52, obs) * uWallOpacity);\n" +
            "        }\n" +
            "    } else {\n" + // Solid Bevel
            "        if (obs > 0.06) {\n" +
            "            float shade = 0.68 + 0.40 * clamp((ot - ob) + (ol - orr) * 0.5, -0.5, 0.8);\n" +
            "            vec3 wallCol = uWallColor * shade + vec3(0.32) * edge;\n" +
            "            col = mix(col, wallCol, smoothstep(0.06, 0.52, obs) * uWallOpacity);\n" +
            "        }\n" +
            "    }\n" +
            "\n" +
            "    fragColor = vec4(clamp(col, 0.0, 1.0), 1.0);\n" +
            "}\n";

    // GPU Ping-Pong Particle Physics Update (RGBA32F/16F: xy=pos[0..1], zw=vel)
    public static final String PARTICLE_UPDATE_FRAG =
            "#version 300 es\n" +
            "precision highp float;\n" +
            "in vec2 vUv;\n" +
            "out vec4 fragColor;\n" +
            "uniform sampler2D uState;\n" +
            "uniform sampler2D uVelocity;\n" +
            "uniform sampler2D uObstacle;\n" +
            "uniform float uDt;\n" +
            "uniform float uTime;\n" +
            "uniform float uAspectRatio;\n" +
            "uniform float uDrag;\n" +
            "uniform float uCoupling;\n" +
            "uniform float uBounce;\n" +
            "uniform vec2 uGravity;\n" +
            "uniform float uParticleGravity;\n" +
            "uniform float uAudioPulse;\n" +
            "uniform int uParticlesOnly;\n" +
            "uniform int uFunPulse;\n" +
            "uniform int uFunRain;\n" +
            "uniform vec4 uTouch;\n" + // xy=pos, z=mode(0=none,1=push/swirl,2=pull,3=repel,4=vortex), w=strength
            "uniform int uFieldCount;\n" +
            "uniform vec4 uFieldPos[16];\n" +
            "uniform vec4 uFieldParam[16];\n" +
            "\n" +
            "float hash(vec2 p) {\n" +
            "    return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453123);\n" +
            "}\n" +
            "\n" +
            "void main() {\n" +
            "    vec4 st = texture(uState, vUv);\n" +
            "    vec2 pos = st.xy;\n" +
            "    vec2 vel = st.zw;\n" +
            "\n" +
            "    // Respawn uninitialized or NaN particles cleanly\n" +
            "    if (pos.x < -0.1 || pos.x > 1.1 || pos.y < -0.1 || pos.y > 1.1 || (pos.x == 0.0 && pos.y == 0.0)) {\n" +
            "        pos = vec2(hash(vUv * 13.7 + uTime * 0.01), hash(vUv * 29.3 + uTime * 0.02));\n" +
            "        vel = vec2((hash(vUv * 7.1) - 0.5) * 0.004, (hash(vUv * 11.3) - 0.5) * 0.004);\n" +
            "    }\n" +
            "\n" +
            "    vec2 fVel = texture(uVelocity, clamp(pos, 0.0, 1.0)).xy;\n" +
            "    vec2 fluidStep = vec2(fVel.x / max(uAspectRatio, 0.25), fVel.y) * 0.00145;\n" +
            "\n" +
            "    float coupleMul = (uParticlesOnly == 1) ? 0.45 : uCoupling;\n" +
            "    vel = vel * uDrag + fluidStep * coupleMul * (1.0 + uAudioPulse * 1.4);\n" +
            "    vel += uGravity * 0.015 * uDt;\n" +
            "    vel.y += uParticleGravity * 0.03 * uDt;\n" +
            "\n" +
            "    if (uFunRain == 1) {\n" +
            "        vel.y -= 0.055 * uDt;\n" +
            "    }\n" +
            "\n" +
            "    if (uFunPulse == 1) {\n" +
            "        vec2 dC = pos - vec2(0.5);\n" +
            "        dC.x *= uAspectRatio;\n" +
            "        float rC = length(dC);\n" +
            "        float wave = sin(rC * 20.0 - uTime * 4.5);\n" +
            "        vel += (dC / max(rC, 0.02)) * wave * 0.012 * uDt;\n" +
            "    }\n" +
            "\n" +
            "    // Direct touch interaction (super responsive in Particles Only mode!)\n" +
            "    if (uTouch.z > 0.5) {\n" +
            "        vec2 dt = pos - uTouch.xy;\n" +
            "        dt.x *= uAspectRatio;\n" +
            "        float td = length(dt);\n" +
            "        float fall = exp(-(td * td) / 0.028);\n" +
            "        vec2 dir = dt / max(td, 0.008);\n" +
            "        int tm = int(uTouch.z + 0.5);\n" +
            "        float ts = uTouch.w;\n" +
            "        if (tm == 1) {\n" + // push + slight swirl
            "            vel += (dir * 0.7 + vec2(-dir.y, dir.x) * 0.5) * fall * ts * 0.045 * uDt;\n" +
            "        } else if (tm == 2) {\n" + // attract
            "            vel -= dir * fall * ts * 0.055 * uDt;\n" +
            "        } else if (tm == 3) {\n" + // repel
            "            vel += dir * fall * ts * 0.060 * uDt;\n" +
            "        } else if (tm == 4) {\n" + // vortex
            "            vel += vec2(-dir.y, dir.x) * fall * ts * 0.062 * uDt;\n" +
            "        }\n" +
            "    }\n" +
            "\n" +
            "    // Direct field objects for crisp particle physics even without fluid\n" +
            "    for (int i = 0; i < 16; i++) {\n" +
            "        if (i >= uFieldCount) break;\n" +
            "        vec4 fp = uFieldPos[i];\n" +
            "        vec4 fr = uFieldParam[i];\n" +
            "        int type = int(fr.x + 0.5);\n" +
            "        float strength = fr.y;\n" +
            "        float radius = max(fp.w, 0.02);\n" +
            "        vec2 diff = pos - fp.xy;\n" +
            "        diff.x *= uAspectRatio;\n" +
            "        float d = length(diff);\n" +
            "        float falloff = exp(-(d * d) / (radius * radius * 1.4));\n" +
            "        if (falloff < 0.002) continue;\n" +
            "        vec2 dir = diff / max(d, 0.004);\n" +
            "        vec2 fwd = vec2(cos(fp.z), sin(fp.z));\n" +
            "        if (type == 0 || type == 1) {\n" +
            "            vel += fwd * strength * falloff * uDt * 0.022;\n" +
            "        } else if (type == 2) {\n" +
            "            vel += vec2(dir.y, -dir.x) * strength * falloff * uDt * 0.028;\n" +
            "        } else if (type == 3) {\n" +
            "            vel += vec2(-dir.y, dir.x) * strength * falloff * uDt * 0.028;\n" +
            "        } else if (type == 4) {\n" +
            "            vel -= dir * strength * falloff * uDt * 0.028;\n" +
            "        } else if (type == 5) {\n" +
            "            vel += dir * strength * falloff * uDt * 0.028;\n" +
            "        } else if (type == 6) {\n" + // Black Hole
            "            vel += (-dir * 1.3 + vec2(dir.y, -dir.x) * 1.4) * strength * falloff * uDt * 0.036;\n" +
            "            if (d < 0.022) {\n" +
            "                pos = vec2(hash(vUv * 51.3 + uTime), hash(vUv * 83.7 + uTime * 1.7));\n" +
            "                vel = vec2(0.0);\n" +
            "            }\n" +
            "        }\n" +
            "    }\n" +
            "\n" +
            "    vec2 nextPos = pos + vel * uDt * 18.0;\n" +
            "\n" +
            "    // Refined bounce & slide off obstacle walls, circles, rects, and custom text!\n" +
            "    float obs = texture(uObstacle, clamp(nextPos, 0.0, 1.0)).r;\n" +
            "    if (obs > 0.35) {\n" +
            "        float e = 0.008;\n" +
            "        float nx = texture(uObstacle, clamp(nextPos + vec2(e, 0.0), 0.0, 1.0)).r\n" +
            "                 - texture(uObstacle, clamp(nextPos - vec2(e, 0.0), 0.0, 1.0)).r;\n" +
            "        float ny = texture(uObstacle, clamp(nextPos + vec2(0.0, e), 0.0, 1.0)).r\n" +
            "                 - texture(uObstacle, clamp(nextPos - vec2(0.0, e), 0.0, 1.0)).r;\n" +
            "        vec2 n = normalize(vec2(-nx, -ny) + vec2(0.0001));\n" +
            "        vel = reflect(vel, n) * uBounce;\n" +
            "        nextPos = pos + n * 0.011;\n" +
            "        if (texture(uObstacle, clamp(nextPos, 0.0, 1.0)).r > 0.45) {\n" +
            "            nextPos = vec2(hash(vUv * 41.3 + uTime), hash(vUv * 73.1 + uTime * 1.3));\n" +
            "            vel = vec2(0.0);\n" +
            "        }\n" +
            "    }\n" +
            "\n" +
            "    nextPos = fract(nextPos + vec2(1.0));\n" +
            "    vel = clamp(vel, vec2(-0.55), vec2(0.55));\n" +
            "    fragColor = vec4(nextPos, vel);\n" +
            "}\n";

    // Universal vertex-attribute particle vertex shader (100% compatible on every ES 3.0 GPU!)
    public static final String PARTICLE_VERT =
            "#version 300 es\n" +
            "precision highp float;\n" +
            "layout(location = 0) in vec2 aPos;\n" +
            "layout(location = 1) in vec2 aVel;\n" +
            "layout(location = 2) in vec3 aColor;\n" +
            "layout(location = 3) in float aSeed;\n" +
            "uniform float uPointSize;\n" +
            "uniform float uAudioPulse;\n" +
            "uniform lowp int uShape;\n" +
            "out vec3 vColor;\n" +
            "out vec2 vVel;\n" +
            "out float vSpeed;\n" +
            "out float vSeed;\n" +
            "\n" +
            "void main() {\n" +
            "    float spd = length(aVel) * 2.1;\n" +
            "    vColor = aColor;\n" +
            "    vVel = aVel;\n" +
            "    vSpeed = spd;\n" +
            "    vSeed = aSeed;\n" +
            "    float sizeBoost = 1.0 + clamp(spd * 0.45, 0.0, 1.1) + uAudioPulse * 0.55;\n" +
            "    float streakMul = (uShape == 1) ? (1.6 + clamp(spd * 1.1, 0.0, 1.4)) : 1.0;\n" +
            "    gl_PointSize = clamp(uPointSize * (0.72 + aSeed * 0.56) * sizeBoost * streakMul, 2.5, 52.0);\n" +
            "    gl_Position = vec4(aPos * 2.0 - 1.0, 0.0, 1.0);\n" +
            "}\n";

    public static final String PARTICLE_FRAG =
            "#version 300 es\n" +
            "precision highp float;\n" +
            "in vec3 vColor;\n" +
            "in vec2 vVel;\n" +
            "in float vSpeed;\n" +
            "in float vSeed;\n" +
            "out vec4 fragColor;\n" +
            "uniform float uOpacity;\n" +
            "uniform float uBrightness;\n" +
            "uniform float uGlow;\n" +
            "uniform lowp int uShape;\n" + // 0=Dot, 1=Streak, 2=Bubble, 3=Diamond, 4=Star, 5=Triangle
            "\n" +
            "void main() {\n" +
            "    vec2 p = gl_PointCoord * 2.0 - 1.0;\n" +
            "    p.y = -p.y;\n" +
            "    float alpha = 0.0;\n" +
            "    float d = length(p);\n" +
            "\n" +
            "    if (uShape == 0) {\n" + // Soft glowing dot
            "        float core = 1.0 - smoothstep(0.12, 0.55, d);\n" +
            "        float halo = exp(-d * d * 3.8) * uGlow;\n" +
            "        alpha = max(core, halo * 0.8);\n" +
            "    } else if (uShape == 1) {\n" + // Velocity-stretched streak
            "        vec2 dir = (length(vVel) > 0.0005) ? normalize(vVel) : vec2(1.0, 0.0);\n" +
            "        float proj = dot(p, dir);\n" +
            "        float perp = dot(p, vec2(-dir.y, dir.x));\n" +
            "        float stretch = mix(0.65, 0.14, clamp(vSpeed, 0.0, 1.0));\n" +
            "        float ell = length(vec2(proj, perp / max(stretch, 0.16)));\n" +
            "        float core = 1.0 - smoothstep(0.15, 0.95, ell);\n" +
            "        float halo = exp(-ell * ell * 2.5) * uGlow * 0.7;\n" +
            "        alpha = max(core, halo);\n" +
            "    } else if (uShape == 2) {\n" + // Bubble ring
            "        float rd = (d - 0.62) * 5.8;\n" +
            "        float ring = exp(-(rd * rd));\n" +
            "        float sh = length(p - vec2(-0.26, 0.28)) * 5.5;\n" +
            "        float shine = exp(-(sh * sh)) * 0.8;\n" +
            "        float fill = (1.0 - smoothstep(0.0, 0.85, d)) * 0.16;\n" +
            "        alpha = clamp(ring + shine + fill, 0.0, 1.0);\n" +
            "    } else if (uShape == 3) {\n" + // Diamond
            "        float dd = abs(p.x) + abs(p.y);\n" +
            "        float core = 1.0 - smoothstep(0.45, 0.75, dd);\n" +
            "        float halo = exp(-dd * dd * 3.2) * uGlow * 0.75;\n" +
            "        alpha = max(core, halo);\n" +
            "    } else if (uShape == 4) {\n" + // 5-point star
            "        float a = (d > 0.0001 ? atan(p.y, p.x) : 0.0) + vSeed * 6.28318;\n" +
            "        float r = 0.55 + 0.30 * cos(a * 5.0);\n" +
            "        float core = 1.0 - smoothstep(r - 0.14, r + 0.08, d);\n" +
            "        float halo = exp(-d * d * 4.0) * uGlow * 0.75;\n" +
            "        alpha = max(core, halo);\n" +
            "    } else {\n" + // Triangle
            "        vec2 tp = p;\n" +
            "        float k = 1.73205;\n" +
            "        tp.x = abs(tp.x) - 0.6;\n" +
            "        tp.y = tp.y + 0.34;\n" +
            "        if (tp.x + k * tp.y > 0.0) tp = vec2(tp.x - k * tp.y, -k * tp.x - tp.y) * 0.5;\n" +
            "        tp.x -= clamp(tp.x, -1.2, 0.0);\n" +
            "        float sd = -length(tp) * sign(tp.y);\n" +
            "        float core = 1.0 - smoothstep(-0.08, 0.08, sd);\n" +
            "        float halo = exp(-d * d * 3.8) * uGlow * 0.55;\n" +
            "        alpha = max(core, halo);\n" +
            "    }\n" +
            "\n" +
            "    if (alpha < 0.02) discard;\n" +
            "    fragColor = vec4(vColor * uBrightness * (0.85 + 0.25 * clamp(vSpeed, 0.0, 1.0)), alpha * uOpacity);\n" +
            "}\n";

    // Crisp vector icon overlay for placeable field objects (with Black Hole + selection highlight!)
    public static final String FIELD_OVERLAY_FRAG =
            "#version 300 es\n" +
            "precision highp float;\n" +
            "in vec2 vUv;\n" +
            "out vec4 fragColor;\n" +
            "uniform float uAspectRatio;\n" +
            "uniform float uTime;\n" +
            "uniform float uOpacity;\n" +
            "uniform vec3 uFieldTint;\n" +
            "uniform int uFieldCount;\n" +
            "uniform int uSelectedIdx;\n" +
            "uniform vec4 uFieldPos[16];\n" +
            "uniform vec4 uFieldParam[16];\n" +
            "uniform vec4 uFieldColor[16];\n" +
            "\n" +
            "void main() {\n" +
            "    vec3 outCol = vec3(0.0);\n" +
            "    float outA = 0.0;\n" +
            "    for (int i = 0; i < 16; i++) {\n" +
            "        if (i >= uFieldCount) break;\n" +
            "        vec4 fp = uFieldPos[i];\n" +
            "        int type = int(uFieldParam[i].x + 0.5);\n" +
            "        vec2 d = vUv - fp.xy;\n" +
            "        d.x *= uAspectRatio;\n" +
            "        float dist = length(d);\n" +
            "        float ring = exp(-pow((dist - 0.026) * 260.0, 2.0));\n" +
            "        float pulse = exp(-pow((dist - 0.026 - mod(uTime * 0.03, 0.03)) * 220.0, 2.0)) * 0.35;\n" +
            "        float dotC = smoothstep(0.008, 0.003, dist);\n" +
            "        float glyph = ring + dotC + pulse;\n" +
            "        vec3 col = mix(uFieldTint, uFieldColor[i].rgb, 0.55);\n" +
            "        if (type == 0 || type == 1) {\n" +
            "            vec2 fwd = vec2(cos(fp.z), sin(fp.z));\n" +
            "            vec2 rgt = vec2(-fwd.y, fwd.x);\n" +
            "            float along = dot(d, fwd);\n" +
            "            float side = abs(dot(d, rgt));\n" +
            "            if (along > 0.008 && along < 0.048 && side < 0.0035) glyph += 0.95;\n" +
            "            if (along > 0.034 && along < 0.050 && side < (0.050 - along) * 0.65) glyph += 0.95;\n" +
            "        } else if (type == 2 || type == 3) {\n" +
            "            float ang = atan(d.y, d.x) + (type == 2 ? -uTime * 3.0 : uTime * 3.0);\n" +
            "            float arcs = smoothstep(0.2, 0.85, sin(ang * 2.0)) * exp(-pow((dist - 0.040) * 220.0, 2.0));\n" +
            "            glyph += arcs * 0.8;\n" +
            "        } else if (type == 4) {\n" +
            "            float inward = exp(-pow((dist - (0.048 - mod(uTime * 0.04, 0.032))) * 220.0, 2.0));\n" +
            "            glyph += inward * 0.7;\n" +
            "        } else if (type == 5) {\n" +
            "            float outward = exp(-pow((dist - (0.018 + mod(uTime * 0.04, 0.032))) * 220.0, 2.0));\n" +
            "            glyph += outward * 0.7;\n" +
            "        } else if (type == 6) {\n" + // Black Hole event horizon
            "            float horizon = exp(-pow((dist - 0.032) * 190.0, 2.0));\n" +
            "            float ang = atan(d.y, d.x) - uTime * 4.2;\n" +
            "            float acc = (0.5 + 0.5 * sin(ang * 3.0)) * exp(-pow((dist - 0.044) * 140.0, 2.0));\n" +
            "            float voidCore = smoothstep(0.025, 0.018, dist);\n" +
            "            col = mix(vec3(0.95, 0.45, 0.15), vec3(0.65, 0.25, 1.0), 0.5 + 0.5 * sin(ang));\n" +
            "            col = mix(col, vec3(0.0), voidCore);\n" +
            "            glyph = max(horizon + acc * 0.9, voidCore);\n" +
            "        }\n" +
            "        if (i == uSelectedIdx) {\n" +
            "            float selRing = exp(-pow((dist - 0.056) * 200.0, 2.0));\n" +
            "            col = mix(col, vec3(0.91, 0.89, 0.85), selRing);\n" +
            "            glyph = max(glyph, selRing);\n" +
            "        }\n" +
            "        float a = clamp(glyph, 0.0, 1.0);\n" +
            "        outCol = max(outCol, col * a);\n" +
            "        outA = max(outA, a);\n" +
            "    }\n" +
            "    if (outA < 0.02) discard;\n" +
            "    fragColor = vec4(outCol, outA * uOpacity);\n" +
            "}\n";
}
