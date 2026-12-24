package com.fluidmotion.app;

import org.json.JSONException;
import org.json.JSONObject;

public class FieldObject {
    public static final int TYPE_EMITTER = 0;
    public static final int TYPE_FAN = 1;
    public static final int TYPE_VORTEX_CW = 2;
    public static final int TYPE_VORTEX_CCW = 3;
    public static final int TYPE_ATTRACTOR = 4;
    public static final int TYPE_REPULSOR = 5;
    public static final int TYPE_BLACK_HOLE = 6;

    public static final String[] TYPE_NAMES = {
            "Emitter", "Fan", "Vortex CW", "Vortex CCW", "Attractor", "Repulsor", "Black Hole"
    };

    public static final String[] TYPE_SHORT = {
            "Emit", "Fan", "Vort+", "Vort-", "Pull", "Push", "Hole"
    };

    public int id;
    public int type;
    public float x; // 0..1 normalized (GL coords: y=0 bottom, y=1 top)
    public float y;
    public float angle; // radians, used for Emitter & Fan
    public float strength; // 0.1..5.0
    public float radius; // 0.02..0.35
    public int color; // ARGB
    public boolean enabled = true;

    public FieldObject() {}

    public FieldObject(int id, int type, float x, float y, float angle, float strength, float radius, int color) {
        this.id = id;
        this.type = type;
        this.x = x;
        this.y = y;
        this.angle = angle;
        this.strength = strength;
        this.radius = radius;
        this.color = color;
        this.enabled = true;
    }

    public FieldObject copy() {
        FieldObject f = new FieldObject(id, type, x, y, angle, strength, radius, color);
        f.enabled = enabled;
        return f;
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("id", id);
            o.put("type", type);
            o.put("x", x);
            o.put("y", y);
            o.put("angle", angle);
            o.put("strength", strength);
            o.put("radius", radius);
            o.put("color", color);
            o.put("enabled", enabled);
        } catch (JSONException ignored) {}
        return o;
    }

    public static FieldObject fromJson(JSONObject o) {
        FieldObject f = new FieldObject();
        f.id = o.optInt("id", 0);
        f.type = o.optInt("type", TYPE_EMITTER);
        f.x = (float) o.optDouble("x", 0.5);
        f.y = (float) o.optDouble("y", 0.5);
        f.angle = (float) o.optDouble("angle", 0.0);
        f.strength = (float) o.optDouble("strength", 1.5);
        f.radius = (float) o.optDouble("radius", 0.08);
        f.color = o.optInt("color", 0xFF22D3EE);
        f.enabled = o.optBoolean("enabled", true);
        return f;
    }
}
