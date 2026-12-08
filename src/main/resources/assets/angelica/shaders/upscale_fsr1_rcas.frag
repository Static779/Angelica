#version 330 core

// FSR 1.0 RCAS (Robust Contrast Adaptive Sharpening), ported from AMD's ffx_fsr1.h (FsrRcasF, 32-bit path).
// Copyright (c) 2021 Advanced Micro Devices, Inc. MIT license, see LICENSE-FSR1.md.
// The divisions are floored so pure black or pure white areas cannot divide by zero.

uniform sampler2D u_Texture;
// FsrRcasCon: exp2(-stops), 1.0 = maximum sharpening
uniform float u_Sharpness;
uniform ivec2 u_InputMax;

out vec4 fragColor;

#define FSR_RCAS_LIMIT (0.25 - (1.0 / 16.0))

vec3 load(ivec2 p) {
    return texelFetch(u_Texture, clamp(p, ivec2(0), u_InputMax), 0).rgb;
}

void main() {
    //    b
    //  d e f
    //    h
    ivec2 sp = ivec2(gl_FragCoord.xy);
    vec3 b = load(sp + ivec2(0, -1));
    vec3 d = load(sp + ivec2(-1, 0));
    vec3 e = load(sp);
    vec3 f = load(sp + ivec2(1, 0));
    vec3 h = load(sp + ivec2(0, 1));

    vec3 mn4 = min(min(b, d), min(f, h));
    vec3 mx4 = max(max(b, d), max(f, h));

    // Largest negative lobe that keeps the result inside [0, 1]
    vec3 hitMin = min(mn4, e) / max(4.0 * mx4, vec3(1.0e-5));
    vec3 hitMax = (1.0 - max(mx4, e)) / min(4.0 * mn4 - 4.0, vec3(-1.0e-5));
    vec3 lobeRGB = max(-hitMin, hitMax);
    float lobe = max(-FSR_RCAS_LIMIT, min(max(lobeRGB.r, max(lobeRGB.g, lobeRGB.b)), 0.0)) * u_Sharpness;

    float rcpL = 1.0 / (4.0 * lobe + 1.0);
    fragColor = vec4((lobe * (b + d + f + h) + e) * rcpL, 1.0);
}
