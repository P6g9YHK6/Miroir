package com.miroir.core;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A picture effect a {@link VideoStep} runs over an area of what's drawn so far, through
 * {@link Overlay#effect}: a GLSL ES 2.0 fragment shader and its uniforms. The shader gets
 * <ul>
 * <li>{@code varying vec2 vUv}: 0 to 1 across the area;</li>
 * <li>{@code uniform sampler2D uPicture}: the area as drawn so far, at {@code vUv};</li>
 * <li>{@code uniform vec2 uSize}: the area's size in pixels;</li>
 * </ul>
 * and the uniforms set here, by name. Its result covers the area, opaque. With a {@link #scale}
 * below 1 it runs on a copy that much smaller, drawn back up (cheap for a blur). A shader that
 * doesn't compile is dropped and said once; the area is then covered black, never left showing.
 */
public final class Effect {
    public final String shader;
    private volatile float scale = 1;
    private final Map<String, float[]> floats = new LinkedHashMap<>();
    private final Map<String, int[]> ints = new LinkedHashMap<>();

    public Effect(String shader) { this.shader = shader; }

    /** Runs on a copy this much smaller, from 0.05 to 1. */
    public Effect scale(float s) {
        scale = Math.max(.05f, Math.min(1, s));
        return this;
    }

    public float scale() { return scale; }

    /** A float, vec2, vec3 or vec4 uniform. */
    public synchronized Effect set(String name, float... v) {
        floats.put(name, v.clone());
        return this;
    }

    /** An int, ivec2, ivec3 or ivec4 uniform. */
    public synchronized Effect setInt(String name, int... v) {
        ints.put(name, v.clone());
        return this;
    }

    public synchronized Map<String, float[]> floats() { return Collections.unmodifiableMap(new LinkedHashMap<>(floats)); }

    public synchronized Map<String, int[]> ints() { return Collections.unmodifiableMap(new LinkedHashMap<>(ints)); }
}
