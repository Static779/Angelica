#version 330 core

// FSR 1.0 EASU (Edge Adaptive Spatial Upsampling), ported from AMD's ffx_fsr1.h (FsrEasuF, 32-bit path).
// Copyright (c) 2021 Advanced Micro Devices, Inc. MIT license, see LICENSE-FSR1.md.
// The four gather4 fetches of the reference are replaced by twelve texelFetch loads with edge clamping.

uniform sampler2D u_Texture;
// FsrEasuCon con0: .xy = input size / output size, .zw = 0.5 * .xy - 0.5
uniform vec4 u_Con0;
// Input size minus one, for clamping taps to the edge
uniform ivec2 u_InputMax;

out vec4 fragColor;

// ffx_a.h approximations; they stay finite at 0, so flat areas cannot produce NaNs
float prxLoRcp(float a) { return uintBitsToFloat(0x7ef07ebbu - floatBitsToUint(a)); }
float prxLoRsq(float a) { return uintBitsToFloat(0x5f347d74u - (floatBitsToUint(a) >> 1u)); }

vec3 load(ivec2 base, int x, int y) {
    return texelFetch(u_Texture, clamp(base + ivec2(x, y), ivec2(0), u_InputMax), 0).rgb;
}

// Luma times 2
float luma(vec3 c) {
    return c.b * 0.5 + (c.r * 0.5 + c.g);
}

// FsrEasuSetF: accumulate direction and length from the '+' around C
//    a
//  b c d
//    e
void easuSet(inout vec2 dir, inout float len, float w, float lA, float lB, float lC, float lD, float lE) {
    float lenX = prxLoRcp(max(abs(lD - lC), abs(lC - lB)));
    float dirX = lD - lB;
    dir.x += dirX * w;
    lenX = clamp(abs(dirX) * lenX, 0.0, 1.0);
    len += lenX * lenX * w;

    float lenY = prxLoRcp(max(abs(lE - lC), abs(lC - lA)));
    float dirY = lE - lA;
    dir.y += dirY * w;
    lenY = clamp(abs(dirY) * lenY, 0.0, 1.0);
    len += lenY * lenY * w;
}

// FsrEasuTapF: one lanczos2-like weighted tap
void easuTap(inout vec3 aC, inout float aW, vec2 off, vec2 dir, vec2 len, float lob, float clp, vec3 c) {
    vec2 v = vec2(off.x * dir.x + off.y * dir.y, off.x * -dir.y + off.y * dir.x);
    v *= len;
    float d2 = min(dot(v, v), clp);
    float wB = (2.0 / 5.0) * d2 - 1.0;
    float wA = lob * d2 - 1.0;
    wB *= wB;
    wA *= wA;
    wB = (25.0 / 16.0) * wB - (25.0 / 16.0 - 1.0);
    float w = wB * wA;
    aC += c * w;
    aW += w;
}

void main() {
    vec2 pp = vec2(ivec2(gl_FragCoord.xy)) * u_Con0.xy + u_Con0.zw;
    vec2 fp = floor(pp);
    pp -= fp;
    ivec2 p = ivec2(fp);

    // 12-tap kernel around f
    //    b c
    //  e f g h
    //  i j k l
    //    n o
    vec3 b = load(p, 0, -1), c = load(p, 1, -1);
    vec3 e = load(p, -1, 0), f = load(p, 0, 0), g = load(p, 1, 0), h = load(p, 2, 0);
    vec3 i = load(p, -1, 1), j = load(p, 0, 1), k = load(p, 1, 1), l = load(p, 2, 1);
    vec3 n = load(p, 0, 2), o = load(p, 1, 2);

    float bL = luma(b), cL = luma(c), eL = luma(e), fL = luma(f), gL = luma(g), hL = luma(h);
    float iL = luma(i), jL = luma(j), kL = luma(k), lL = luma(l), nL = luma(n), oL = luma(o);

    // Bilinear blend of the direction and length found around f, g, j and k
    vec2 dir = vec2(0.0);
    float len = 0.0;
    easuSet(dir, len, (1.0 - pp.x) * (1.0 - pp.y), bL, eL, fL, gL, jL);
    easuSet(dir, len, pp.x * (1.0 - pp.y), cL, fL, gL, hL, kL);
    easuSet(dir, len, (1.0 - pp.x) * pp.y, fL, iL, jL, kL, nL);
    easuSet(dir, len, pp.x * pp.y, gL, jL, kL, lL, oL);

    // Normalize the direction, falling back to horizontal near zero
    vec2 dir2 = dir * dir;
    float dirR = dir2.x + dir2.y;
    bool zro = dirR < 1.0 / 32768.0;
    dirR = zro ? 1.0 : prxLoRsq(dirR);
    dir.x = zro ? 1.0 : dir.x;
    dir *= dirR;

    // Shape the length, stretch the kernel along edges and pick the negative lobe
    len = len * 0.5;
    len *= len;
    float stretch = dot(dir, dir) * prxLoRcp(max(abs(dir.x), abs(dir.y)));
    vec2 len2 = vec2(1.0 + (stretch - 1.0) * len, 1.0 - 0.5 * len);
    float lob = 0.5 + ((1.0 / 4.0 - 0.04) - 0.5) * len;
    float clp = prxLoRcp(lob);

    vec3 min4 = min(min(f, g), min(j, k));
    vec3 max4 = max(max(f, g), max(j, k));

    vec3 aC = vec3(0.0);
    float aW = 0.0;
    easuTap(aC, aW, vec2( 0.0, -1.0) - pp, dir, len2, lob, clp, b);
    easuTap(aC, aW, vec2( 1.0, -1.0) - pp, dir, len2, lob, clp, c);
    easuTap(aC, aW, vec2(-1.0,  1.0) - pp, dir, len2, lob, clp, i);
    easuTap(aC, aW, vec2( 0.0,  1.0) - pp, dir, len2, lob, clp, j);
    easuTap(aC, aW, vec2( 0.0,  0.0) - pp, dir, len2, lob, clp, f);
    easuTap(aC, aW, vec2(-1.0,  0.0) - pp, dir, len2, lob, clp, e);
    easuTap(aC, aW, vec2( 1.0,  1.0) - pp, dir, len2, lob, clp, k);
    easuTap(aC, aW, vec2( 2.0,  1.0) - pp, dir, len2, lob, clp, l);
    easuTap(aC, aW, vec2( 2.0,  0.0) - pp, dir, len2, lob, clp, h);
    easuTap(aC, aW, vec2( 1.0,  0.0) - pp, dir, len2, lob, clp, g);
    easuTap(aC, aW, vec2( 1.0,  2.0) - pp, dir, len2, lob, clp, o);
    easuTap(aC, aW, vec2( 0.0,  2.0) - pp, dir, len2, lob, clp, n);

    // Normalize and remove ringing by clamping to the four nearest
    fragColor = vec4(min(max4, max(min4, aC / aW)), 1.0);
}
