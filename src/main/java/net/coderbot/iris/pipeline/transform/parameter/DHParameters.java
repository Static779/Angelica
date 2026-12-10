package net.coderbot.iris.pipeline.transform.parameter;

import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import com.gtnewhorizons.angelica.glsm.texture.TextureType;
import net.coderbot.iris.helpers.Tri;
import net.coderbot.iris.pipeline.transform.Patch;
import net.coderbot.iris.shaderpack.texture.TextureStage;

public class DHParameters extends Parameters {
    /** Bump when the DH transformers change what they inject, so cached transforms from older builds are not reused. */
    private static final int DH_TRANSFORM_VERSION = 3;

    /**
     * True when the vertex stage feeds the fragment stage directly, so the LOD texture data (tile id, block position)
     * can be passed along as varyings. With a geometry or tessellation stage in between it is not passed and
     * dh_hasTexture() reports false.
     */
    public final boolean passLodTextureData;

    /** dhTexturedLodsDebug: tint LOD faces by whether they carry a block texture. Part of the cache key. */
    public final boolean lodTextureDebug;

    public DHParameters(Patch patch, Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> textureMap) {
        this(patch, textureMap, false);
    }

    public DHParameters(Patch patch, Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> textureMap, boolean passLodTextureData) {
        this(patch, textureMap, passLodTextureData, false);
    }

    public DHParameters(Patch patch, Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> textureMap, boolean passLodTextureData, boolean lodTextureDebug) {
        super(patch, textureMap);
        this.passLodTextureData = passLodTextureData;
        this.lodTextureDebug = passLodTextureData && lodTextureDebug;
    }

    @Override
    public TextureStage getTextureStage() {
        return TextureStage.GBUFFERS_AND_SHADOW;
    }

    @Override
    public void appendDiskKey(ShaderDiskCache.Key k) {
        super.appendDiskKey(k);
        k.i(DH_TRANSFORM_VERSION).b(passLodTextureData).b(lodTextureDebug);
    }

    @Override
    public int hashCode() {
        return 31 * (31 * super.hashCode() + (passLodTextureData ? 1231 : 1237)) + (lodTextureDebug ? 1231 : 1237);
    }

    @Override
    public boolean equals(Object obj) {
        return super.equals(obj) && obj instanceof DHParameters other && other.passLodTextureData == passLodTextureData
            && other.lodTextureDebug == lodTextureDebug;
    }
}
