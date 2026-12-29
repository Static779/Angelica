package net.coderbot.iris.pipeline.transform;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TerrainPrepassInjectorTest {

    private static final String VERTEX = "#version 330 core\nout vec2 uv;\nvoid main() { uv = vec2(0.0); gl_Position = vec4(0.0); }\n";

    private static final String ALPHA_TEST = "uniform float iris_currentAlphaTest;\nuniform int iris_currentAlphaFunc;\n"
        + "bool iris_alphaTestPass(float a) { return a > iris_currentAlphaTest; }\n";

    private static String fragment(String globals, String body) {
        return "#version 430 core\nin vec2 uv;\nuniform sampler2D gtexture;\nlayout (location = 0) out vec4 iris_FragData0;\nlayout (location = 1) out vec4 iris_FragData1;\n"
            + ALPHA_TEST + globals + "\nvoid main() {\n" + body + "\nif (!iris_alphaTestPass(iris_FragData0.a)) discard;\n}\n";
    }

    private static TerrainPrepassInjector.Result inject(String globals, String body) {
        return TerrainPrepassInjector.inject(VERTEX, null, fragment(globals, body), new int[] {0, 6});
    }

    private static String injected(String globals, String body) {
        final TerrainPrepassInjector.Result result = inject(globals, body);
        assertNull(result.refusal());
        assertNotNull(result.fragment());
        return result.fragment();
    }

    private static void assertRefused(String globals, String body, String reason) {
        final TerrainPrepassInjector.Result result = inject(globals, body);
        assertNull(result.fragment());
        assertTrue(result.refusal().contains(reason), result.refusal());
    }

    @Test
    void depthPathComesFirstAndLeavesThePackCodeAsItWas() {
        final String body = "vec4 c = texture(gtexture, uv);\niris_FragData0 = c;\niris_FragData1 = vec4(1.0);";
        final String out = injected("", body);
        final String main = out.substring(out.indexOf("void main()"));
        assertTrue(main.startsWith("void main() {\nif (angelica_terrainPrepass == 1) { angelica_dp_main(); return; }\n"), main);
        assertTrue(main.contains(body), "the pack's main is unchanged");
        final String copy = out.substring(out.indexOf("void angelica_dp_main() {"));
        assertTrue(copy.contains("vec4 angelica_dp_iris_FragData0;"), "outputs are locals of the copy");
        assertTrue(copy.contains("if (!angelica_dpAlphaTestPass(angelica_dp_iris_FragData0.a)) discard;"), copy);
        assertFalse(copy.contains(" iris_FragData"), "the copy never touches a real output");
    }

    @Test
    void functionsThatWriteAnOutputAreCopiedThroughEveryCaller() {
        final String out = injected("void inner(vec4 v) { iris_FragData0 = v; }\nvoid outer(vec4 v) { inner(v); }\nfloat plain() { return 1.0; }", "outer(vec4(plain()));");
        assertTrue(out.contains("void angelica_dp_inner(vec4 v) { angelica_dp_iris_FragData0 = v; }"), out);
        assertTrue(out.contains("void angelica_dp_outer(vec4 v) { angelica_dp_inner(v); }"), out);
        assertTrue(out.contains("angelica_dp_outer(vec4(plain()));"), out);
        assertFalse(out.contains("angelica_dp_plain"), "nothing else is copied");
        final String copy = out.substring(out.indexOf("void angelica_dp_main() {"));
        assertFalse(copy.contains("vec4 angelica_dp_iris_FragData0;"), "the copied functions need the output as a global");
    }

    @Test
    void membersThatShareAnOutputNameAreNotRenamed() {
        final String out = injected("struct Surface { vec4 iris_FragData0; };", "Surface s; s.iris_FragData0 = vec4(1.0);\niris_FragData0 = s.iris_FragData0;");
        assertTrue(out.contains("angelica_dp_iris_FragData0 = s.iris_FragData0;"), out);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "layout(rgba8) uniform image2D img;|imageStore(img, ivec2(0), vec4(1.0));|writes to an image",
        "layout(r32ui) uniform uimage2D img;|uint x = imageAtomicMin(img, ivec2(0), 1u);|writes to an image",
        "layout(std430, binding = 2) buffer Data { uint counts[]; } data;|data.counts[0] = 1u;|storage buffer",
        "layout(std430, binding = 2) buffer Data { uint counts[]; };|counts[1]++;|storage buffer",
        "layout(std430, binding = 2) buffer Data { uint counts[]; };|atomicAdd(counts[0], 1u);|atomics",
        "layout(std430, binding = 2) buffer Data { uint counts[]; }; void put(inout uint x) { x = 2u; }|put(counts[0]);|storage buffer",
        "layout(std430, binding = 2) buffer Data { float f; } data;|float x = modf(uv.x, data.f);|storage buffer",
        "#define WRITE(c) imageStore(img, ivec2(0), c)||preprocessor",
        "|gl_FragDepth = 0.5;|gl_FragDepth",
        "uniform sampler2D depthtex0;|float d = texture(depthtex0, uv).r;|reads the depth buffer",
        "uniform sampler2D colortex6;|vec4 d = texture(colortex6, uv);|while drawing terrain into it",
        "uniform sampler2D gaux3;|vec4 d = texture(gaux3, uv);|while drawing terrain into it",
        "layout(early_fragment_tests) in;||early_fragment_tests",
    })
    void refusesWhatCouldChangeThePicture(String globals, String body, String reason) {
        assertRefused(globals == null ? "" : globals, body == null ? "" : body, reason);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "layout(rgba8) uniform image2D img; void unused() { imageStore(img, ivec2(0), vec4(1.0)); }|",
        "layout(rgba8) uniform image2D img;|vec4 v = imageLoad(img, ivec2(0));",
        "layout(std430, binding = 2) buffer Data { uint counts[]; };|uint c = counts[0];",
        "uniform sampler2D colortex7;|vec4 d = texture(colortex7, uv);",
        "uniform sampler2D depthtex1;|float d = texture(depthtex1, uv).r;",
    })
    void acceptsWhatOnlyLooksRisky(String globals, String body) {
        assertNull(inject(globals, body == null ? "" : body).refusal());
    }

    @Test
    void copiesSeeWhatThePackDeclaresAfterMain() {
        final String source = "#version 430 core\nlayout (location = 0) out vec4 iris_FragData0;\n" + ALPHA_TEST
            + "void late();\nvoid main() { late(); if (!iris_alphaTestPass(iris_FragData0.a)) discard; }\nconst vec4 value = vec4(1.0);\nvoid late() { iris_FragData0 = value; }\n";
        final String out = TerrainPrepassInjector.inject(VERTEX, null, source, new int[] {0}).fragment();
        assertTrue(out.indexOf("void angelica_dp_late() { angelica_dp_iris_FragData0 = value; }") > out.indexOf("const vec4 value"), out);
    }

    @Test
    void vertexPositionIsInvariantOnce() {
        final String once = TerrainPrepassInjector.inject(VERTEX, null, fragment("", ""), new int[] {0}).vertex();
        assertTrue(once.startsWith("#version 330 core\ninvariant gl_Position;\nout vec2 uv;"), once);
        assertEquals(once, TerrainPrepassInjector.inject(once, null, fragment("", ""), new int[] {0}).vertex());
    }

    @Test
    void aPacksOwnPrepassIsCompiledOut() {
        final String out = injected("uniform int nhTerrainPrepass;", "if (nhTerrainPrepass == 1) discard;");
        assertTrue(out.contains("const int nhTerrainPrepass = 0;"), out);
        assertFalse(out.contains("uniform int nhTerrainPrepass"), out);
    }

    @Test
    void refusesVertexSideEffectsAndGeometry() {
        final String writes = "#version 430 core\nlayout(r32ui) uniform uimage3D vox;\nvoid put() { imageStore(vox, ivec3(0), uvec4(1u)); }\nvoid main() { put(); gl_Position = vec4(0.0); }\n";
        assertTrue(TerrainPrepassInjector.inject(writes, null, fragment("", ""), new int[] {0}).refusal().contains("vertex shader writes to an image"));
        assertEquals("the pack's terrain uses a geometry shader", TerrainPrepassInjector.inject(VERTEX, "#version 330 core\nvoid main() {}\n", fragment("", ""), new int[] {0}).refusal());
    }
}
