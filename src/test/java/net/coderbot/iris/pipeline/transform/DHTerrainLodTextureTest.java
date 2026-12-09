package net.coderbot.iris.pipeline.transform;

import it.unimi.dsi.fastutil.objects.Object2ObjectMaps;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Textured Distant Horizons LODs: a pack that calls dh_hasTexture() / dh_sampleTexture() under
 * DISTANT_HORIZONS_TEXTURES (the upstream Iris contract) must get both functions, the atlas sampler and the
 * varyings that carry the tile id and block position from the vertex stage.
 */
class DHTerrainLodTextureTest {

    private static final String VERTEX = """
        #version 130
        flat out int mat;
        out vec4 glColor;
        void main() {
            gl_Position = gl_ModelViewProjectionMatrix * gl_Vertex;
            mat = dhMaterialId;
            glColor = gl_Color;
        }
        """;

    private static final String FRAGMENT = """
        #version 130
        flat in int mat;
        in vec4 glColor;
        void main() {
            vec4 color = vec4(glColor.rgb, 1.0);
            if (dh_hasTexture()) {
                vec4 that = dh_sampleTexture();
                vec3 clampedColor = clamp(color.rgb * (that.rgb * 2.0), 0.0, 1.0);
                color.rgb = mix(color.rgb, clampedColor, that.a);
            }
            /* DRAWBUFFERS:0 */
            gl_FragData[0] = color;
        }
        """;

    private static final String GEOMETRY = """
        #version 150
        layout(triangles) in;
        layout(triangle_strip, max_vertices = 3) out;
        void main() {
            for (int i = 0; i < 3; i++) {
                gl_Position = gl_in[i].gl_Position;
                EmitVertex();
            }
            EndPrimitive();
        }
        """;

    private static int previousMaxGlslVersion;

    @BeforeAll
    static void pinGlslVersion() {
        previousMaxGlslVersion = TransformTestSupport.pinGlslVersion(460);
    }

    @AfterAll
    static void restoreGlslVersion() {
        TransformTestSupport.restoreGlslVersion(previousMaxGlslVersion);
    }

    @BeforeEach
    void clearCaches() {
        TransformTestSupport.clearCaches();
    }

    private static void dump(String name, String source) throws IOException {
        // Set ANGELICA_DH_LOD_TEXTURE_DUMP to a folder to keep the patched shaders, e.g. to run them through glslangValidator.
        final String dir = System.getenv("ANGELICA_DH_LOD_TEXTURE_DUMP");
        if (dir == null) return;
        final Path out = Paths.get(dir);
        Files.createDirectories(out);
        Files.write(out.resolve(name), source.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void vertexFeedsFragmentTheTileIdAndBlockPosition() throws IOException {
        final Map<PatchShaderType, String> result = TransformPatcher.patchDHTerrain("dh_terrain_test", VERTEX, null, null, null, FRAGMENT, Object2ObjectMaps.emptyMap());
        assertNotNull(result);
        final String vertex = result.get(PatchShaderType.VERTEX);
        final String fragment = result.get(PatchShaderType.FRAGMENT);
        assertNotNull(vertex);
        assertNotNull(fragment);
        dump("dh_terrain.vert", vertex);
        dump("dh_terrain.frag", fragment);

        assertTrue(vertex.contains("iris_TexId"), vertex);
        assertTrue(vertex.contains("iris_vBlockPos"), vertex);
        assertTrue(fragment.contains("uniform sampler2D dhBlockAtlas"), fragment);
        assertTrue(fragment.contains("iris_dhBlockAtlasReady"), fragment);
        assertTrue(fragment.contains("textureGrad"), fragment);
    }

    @Test
    void geometryStageGetsStubsInsteadOfVaryings() throws IOException {
        final Map<PatchShaderType, String> result = TransformPatcher.patchDHTerrain("dh_terrain_geo_test", VERTEX, null, null, GEOMETRY, FRAGMENT, Object2ObjectMaps.emptyMap());
        assertNotNull(result);
        final String vertex = result.get(PatchShaderType.VERTEX);
        final String fragment = result.get(PatchShaderType.FRAGMENT);
        dump("dh_terrain_geo.vert", vertex);
        dump("dh_terrain_geo.frag", fragment);

        assertFalse(vertex.contains("iris_TexId"), vertex);
        assertFalse(fragment.contains("dhBlockAtlas"), fragment);
        assertTrue(fragment.contains("dh_hasTexture"), fragment);
    }
}
