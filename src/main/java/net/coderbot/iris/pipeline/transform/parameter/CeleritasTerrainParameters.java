package net.coderbot.iris.pipeline.transform.parameter;

import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import net.coderbot.iris.pipeline.transform.Patch;
import net.coderbot.iris.shaderpack.texture.TextureStage;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexType;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchMode;

public class CeleritasTerrainParameters extends Parameters {
	public final ChunkVertexType vertexType;
	public final VertexFetchMode vertexFetchMode;
	public final boolean chunkFade;
	/** The source is the pack's block entity program, and the vertices are baked item icons. */
	public final boolean bakedItems;
	public final boolean hasGeometry;
	// WARNING: adding new fields requires updating hashCode and equals methods!

	public CeleritasTerrainParameters(Patch patch, ChunkVertexType vertexType, VertexFetchMode vertexFetchMode, boolean chunkFade) {
		this(patch, vertexType, vertexFetchMode, chunkFade, false, false);
	}

	public CeleritasTerrainParameters(Patch patch, ChunkVertexType vertexType, VertexFetchMode vertexFetchMode, boolean chunkFade, boolean bakedItems, boolean hasGeometry) {
		super(patch, null);
		this.vertexType = vertexType;
		this.vertexFetchMode = vertexFetchMode;
		this.chunkFade = chunkFade;
		this.bakedItems = bakedItems;
		this.hasGeometry = hasGeometry;
	}

	@Override
	public TextureStage getTextureStage() {
		return TextureStage.GBUFFERS_AND_SHADOW;
	}

	@Override
	public void appendDiskKey(ShaderDiskCache.Key k) {
		super.appendDiskKey(k);
		k.b(chunkFade);
		k.b(bakedItems);
		k.b(hasGeometry);
	}

	@Override
	public int hashCode() {
		final int prime = 31;
		int result = super.hashCode();
		result = prime * result + vertexType.hashCode();
		result = prime * result + vertexFetchMode.hashCode();
		result = prime * result + Boolean.hashCode(chunkFade);
		result = prime * result + Boolean.hashCode(bakedItems);
		result = prime * result + Boolean.hashCode(hasGeometry);
		return result;
	}

	@Override
	public boolean equals(Object obj) {
		if (this == obj)
			return true;
		if (!super.equals(obj))
			return false;
		final CeleritasTerrainParameters other = (CeleritasTerrainParameters) obj;
		return vertexType == other.vertexType && vertexFetchMode == other.vertexFetchMode && chunkFade == other.chunkFade
			&& bakedItems == other.bakedItems && hasGeometry == other.hasGeometry;
	}
}
