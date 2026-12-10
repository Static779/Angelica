package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import net.coderbot.iris.pipeline.transform.parameter.DHParameters;
import net.coderbot.iris.pipeline.transform.parameter.Parameters;
import org.taumc.glsl.Transformer;

public class DHTerrainTransformer {
    public static void transform(Transformer transformer, Parameters parameters, int glslVersion) {
        CommonTransformer.transform(transformer, parameters, true, glslVersion);

        transformer.replaceExpression("gl_TextureMatrix[0]", "mat4(1.0)");
        transformer.replaceExpression("gl_TextureMatrix[1]", "mat4(1.0)");
        transformer.rename("gl_ProjectionMatrix", "iris_ProjectionMatrix");

        if (parameters.type == ShaderType.VERTEX) {
            // Alias of gl_MultiTexCoord1 on 1.15+ for OptiFine
            // See https://github.com/IrisShaders/Iris/issues/1149
            transformer.rename("gl_MultiTexCoord2", "gl_MultiTexCoord1");

            transformer.replaceExpression("gl_MultiTexCoord0", "vec4(0.0, 0.0, 0.0, 1.0)");
            transformer.replaceExpression("gl_MultiTexCoord1", "vec4(_vert_tex_light_coord, 0.0, 1.0)");

            replaceGlMultiTexCoordBounded(transformer, 4, 7);
        }

        transformer.rename("gl_Color", "_vert_color");

        if (parameters.type == ShaderType.VERTEX) {
            transformer.replaceExpression("gl_Normal", "_vert_normal");
        }

        transformer.replaceExpression("gl_NormalMatrix", "iris_NormalMatrix");
        addIfNotExists(transformer, "iris_NormalMatrix", "uniform mat3 iris_NormalMatrix;");
        addIfNotExists(transformer, "iris_ModelViewMatrixInverse", "uniform mat4 iris_ModelViewMatrixInverse;");
        addIfNotExists(transformer, "iris_ProjectionMatrixInverse", "uniform mat4 iris_ProjectionMatrixInverse;");

        transformer.rename("gl_ModelViewMatrix", "iris_ModelViewMatrix");
        transformer.rename("gl_ModelViewMatrixInverse", "iris_ModelViewMatrixInverse");
        transformer.rename("gl_ProjectionMatrixInverse", "iris_ProjectionMatrixInverse");

        final boolean passLodTextureData = parameters instanceof DHParameters dh && dh.passLodTextureData;
        final boolean lodTextureDebug = parameters instanceof DHParameters dhd && dhd.lodTextureDebug;
        if (parameters.type == ShaderType.FRAGMENT) {
            injectLodTextureFunctions(transformer, passLodTextureData);
        }

        if (parameters.type == ShaderType.VERTEX) {
            if (transformer.containsCall("ftransform")) {
                transformer.injectFunction("vec4 ftransform() { return gl_ModelViewProjectionMatrix * gl_Vertex; }");
            }

            addIfNotExists(transformer, "iris_ProjectionMatrix", "uniform mat4 iris_ProjectionMatrix;");
            addIfNotExists(transformer, "iris_ModelViewMatrix", "uniform mat4 iris_ModelViewMatrix;");
            transformer.injectFunction("vec4 getVertexPosition() { return vec4(modelOffset + _vert_position, 1.0); }");
            transformer.replaceExpression("gl_Vertex", "getVertexPosition()");

            injectVertInit(transformer, passLodTextureData, lodTextureDebug);
        } else {
            addIfNotExists(transformer, "iris_ModelViewMatrix", "uniform mat4 iris_ModelViewMatrix;");
            addIfNotExists(transformer, "iris_ProjectionMatrix", "uniform mat4 iris_ProjectionMatrix;");
        }

        transformer.replaceExpression("gl_ModelViewProjectionMatrix", "(iris_ProjectionMatrix * iris_ModelViewMatrix)");
        ShaderTransformer.applyIntelHd4000Workaround(transformer);
    }

    /**
     * Textured LODs, same pack-facing contract as upstream Iris: under DISTANT_HORIZONS_TEXTURES a pack may call
     * dh_hasTexture() and dh_sampleTexture() in its dh_terrain / dh_water fragment shader. The sample is DH's
     * "colour ratio" tile (0.5 = the LOD's flat colour), so packs apply it as colour * (tile.rgb * 2.0).
     * DH hands the tile id in irisExtra.zw and the face in irisExtra.y; tiles are 16 px, 256 per atlas row.
     */
    private static void injectLodTextureFunctions(Transformer transformer, boolean passLodTextureData) {
        if (transformer.hasVariable("dh_hasTexture") || transformer.hasVariable("dh_sampleTexture")) {
            // The pack brings its own; leave it alone.
            return;
        }
        if (!passLodTextureData) {
            transformer.injectFunction("bool dh_hasTexture() { return false; }");
            transformer.injectFunction("vec4 dh_sampleTexture() { return vec4(0.5, 0.5, 0.5, 0.0); }");
            return;
        }
        addIfNotExists(transformer, "dhBlockAtlas", "uniform sampler2D dhBlockAtlas;");
        addIfNotExists(transformer, "iris_dhBlockAtlasReady", "uniform int iris_dhBlockAtlasReady;");
        addIfNotExists(transformer, "iris_TexId", "flat in uvec2 iris_TexId;");
        addIfNotExists(transformer, "iris_vBlockPos", "in vec3 iris_vBlockPos;");
        transformer.injectFunction("bool dh_hasTexture() { return iris_TexId.x != 0u && iris_dhBlockAtlasReady != 0; }");
        transformer.injectFunction(
            "vec4 dh_sampleTexture() {"
                // face uv before fract(), so the derivatives stay smooth across block edges
                + " vec3 p = iris_vBlockPos;"
                + " vec2 raw;"
                + " if (iris_TexId.y == 0u) { raw = vec2(p.x, -p.z); }"        // down
                + " else if (iris_TexId.y == 1u) { raw = vec2(p.x, p.z); }"    // up
                + " else if (iris_TexId.y == 2u) { raw = vec2(-p.x, -p.y); }"  // north
                + " else if (iris_TexId.y == 3u) { raw = vec2(p.x, -p.y); }"   // south
                + " else if (iris_TexId.y == 4u) { raw = vec2(p.z, -p.y); }"   // west
                + " else { raw = vec2(-p.z, -p.y); }"                          // east
                + " vec2 tileScale = 16.0 / vec2(textureSize(dhBlockAtlas, 0));"
                + " vec2 tileOrigin = vec2(float(iris_TexId.x % 256u), float(iris_TexId.x / 256u)) * tileScale;"
                + " vec2 gx = dFdx(raw);"
                + " vec2 gy = dFdy(raw);"
                // stay at or below mip 3 (2x2 texels per tile); smaller mips would blend neighbouring tiles
                + " float g = max(dot(gx, gx), dot(gy, gy));"
                + " if (g > 0.25) { float s = inversesqrt(g * 4.0); gx *= s; gy *= s; }"
                + " return textureGrad(dhBlockAtlas, tileOrigin + fract(raw) * tileScale, gx * tileScale, gy * tileScale);"
                + " }"
        );
    }

    public static void injectVertInit(Transformer transformer) {
        injectVertInit(transformer, false);
    }

    public static void injectVertInit(Transformer transformer, boolean passLodTextureData) {
        injectVertInit(transformer, passLodTextureData, false);
    }

    /**
     * @param lodTextureDebug dhTexturedLodsDebug: tint the vertex colour green where DH gave the face a block texture
     *                        (tile id != 0) and magenta where it did not, so the reach of LOD textures shows on screen.
     */
    public static void injectVertInit(Transformer transformer, boolean passLodTextureData, boolean lodTextureDebug) {
        addIfNotExists(transformer, "_vert_position", "vec3 _vert_position;");
        addIfNotExists(transformer, "_vert_tex_light_coord", "vec2 _vert_tex_light_coord;");
        addIfNotExists(transformer, "dhMaterialId", "int dhMaterialId;");
        addIfNotExists(transformer, "_vert_color", "vec4 _vert_color;");
        addIfNotExists(transformer, "_vert_normal", "vec3 _vert_normal;");
        addIfNotExists(transformer, "mircoOffset", "uniform float mircoOffset;");
        addIfNotExists(transformer, "modelOffset", "uniform vec3 modelOffset;");
        addIfNotExists(transformer, "iris_color", "in vec4 iris_color;");
        addIfNotExists(transformer, "vPosition", "in uvec4 vPosition;");
        addIfNotExists(transformer, "irisExtra", "in uvec4 irisExtra;");
        if (passLodTextureData) {
            addIfNotExists(transformer, "iris_TexId", "flat out uvec2 iris_TexId;");
            addIfNotExists(transformer, "iris_vBlockPos", "out vec3 iris_vBlockPos;");
        }

        transformer.injectFunction("const vec3 irisNormals[6] = vec3[](vec3(0,-1,0), vec3(0,1,0), vec3(0,0,-1), vec3(0,0,1), vec3(-1,0,0), vec3(1,0,0));");
        transformer.injectFunction(
            "void _vert_init() {"
                + " uint meta = vPosition.a;"
                + " uint mirco = (meta & 0xFF00u) >> 8u;"
                + " float mx = (mirco & 1u) != 0u ? mircoOffset : 0.0;"
                + " mx = (mirco & 2u) != 0u ? -mx : mx;"
                + " float my = (mirco & 4u) != 0u ? mircoOffset : 0.0;"
                + " my = (mirco & 8u) != 0u ? -my : my;"
                + " float mz = (mirco & 16u) != 0u ? mircoOffset : 0.0;"
                + " mz = (mirco & 32u) != 0u ? -mz : mz;"
                + " uint lights = meta & 0xFFu;"
                + " _vert_position = (vPosition.xyz + vec3(mx, my, mz));"
                + " _vert_normal = irisNormals[int(irisExtra.y)];"
                + " dhMaterialId = int(irisExtra.x);"
                + " _vert_tex_light_coord = vec2((float(lights / 16u) + 0.5) / 16.0, (mod(float(lights), 16.0) + 0.5) / 16.0);"
                + " _vert_color = iris_color * iris_ColorModulator;"
                + (passLodTextureData
                    ? " iris_vBlockPos = vec3(vPosition.xyz); iris_TexId = uvec2(irisExtra.z | (irisExtra.w << 8u), irisExtra.y);"
                    : "")
                + (passLodTextureData && lodTextureDebug
                    ? " _vert_color.rgb = mix(_vert_color.rgb, (irisExtra.z | (irisExtra.w << 8u)) != 0u ? vec3(0.15, 0.95, 0.2) : vec3(0.95, 0.1, 0.85), 0.65);"
                    : "")
                + " }"
        );
        transformer.prependMain("_vert_init();");
    }

    private static void addIfNotExists(Transformer transformer, String name, String code) {
        if (!transformer.hasVariable(name)) {
            transformer.injectVariable(code);
        }
    }

    private static void replaceGlMultiTexCoordBounded(Transformer transformer, int from, int to) {
        for (int i = from; i <= to; i++) {
            transformer.replaceExpression("gl_MultiTexCoord" + i, "vec4(0.0, 0.0, 0.0, 1.0)");
        }
    }
}
