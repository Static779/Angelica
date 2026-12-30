package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.ffp.InstancedAttribs;
import com.gtnewhorizons.angelica.glsm.hooks.ImmediateExtendedAttribHandler;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.rendering.celeritas.iris.BlockRenderContext;
import com.gtnewhorizons.angelica.rendering.celeritas.iris.IrisQuadRelativeChunkVertexType;
import net.coderbot.iris.pipeline.transform.parameter.AttributeParameters;
import net.coderbot.iris.pipeline.transform.parameter.CeleritasTerrainParameters;
import org.antlr.v4.runtime.ParserRuleContext;
import org.taumc.glsl.Transformer;
import org.taumc.glsl.grammar.GLSLParser;

class EntityPatcher {

	private static final String[] ID_NAMES = { "entityId", "blockEntityId", "currentRenderedItemId" };
	private static final String[] ID_COMPONENTS = { ".x", ".y", ".z" };

	public static void patchEntityId(Transformer transformer, AttributeParameters parameters) {
		final boolean instanced = hasInstanceAttributes(parameters);
		final String input = instanced ? "iris_InstEntity" : "iris_Entity";
		if (parameters.type == ShaderType.VERTEX) {
			final int location = instanced ? InstancedAttribs.LOC_ENTITY : ImmediateExtendedAttribHandler.LOC_ENTITY_IDS;
			removeIfDeclared(transformer, "iris_Entity");
			removeIfDeclared(transformer, "iris_InstEntity");
			transformer.injectVariable("layout(location = " + location + ") in vec4 " + input + ";");
		}
		patchIds(transformer, parameters.type, parameters.hasGeometry, parameters.hasTesselation,
			"ivec3 iris_ids = ivec3(round(" + input + ".xyz * 65535.0)); "
			+ "iris_entityInfo = ivec3(iris_ids.x == 65535 ? -1 : iris_ids.x, iris_ids.y == 65535 ? -1 : iris_ids.y, "
			+ "iris_ids.z == 65535 ? -1 : iris_ids.z); ");
	}

	/**
	 * Gives a block entity program the ids of a baked icon from its vertices. They are the ones the item renderers set
	 * for a live icon: a cube is block entity 1 with the item id of its block (MixinRenderBlocks_ItemId), a flat icon has
	 * no item id and keeps the id of the block it is drawn on.
	 */
	public static void patchBakedItemIds(Transformer transformer, CeleritasTerrainParameters parameters) {
		final String read;
		if (parameters.vertexType instanceof IrisQuadRelativeChunkVertexType) {
			read = "ivec2 iris_icon = iris_ComputeEntity().xy; if (iris_icon.x != -1) iris_icon.x &= 0xFFFF; ";
		} else {
			if (parameters.type == ShaderType.VERTEX) transformer.injectVariable("in uint mc_Entity;");
			read = "ivec2 iris_icon = ivec2(int((mc_Entity >> 1u) & 0xFFFFu) - 1, int(mc_Entity & 1u)); ";
		}
		patchIds(transformer, parameters.type, parameters.hasGeometry, false, read
			+ "iris_entityInfo = iris_icon.y == " + BlockRenderContext.CUBE_ICON + " ? ivec3(-1, 1, max(iris_icon.x, 0)) : ivec3(-1, max(iris_icon.x, 0), 0); ");
	}

	private static void patchIds(Transformer transformer, ShaderType type, boolean hasGeometry, boolean hasTesselation, String vertexInfo) {
		final String geometryIn = hasTesselation ? "iris_entityInfoTES" : "iris_entityInfo";
		final String info = switch (type) {
			case GEOMETRY -> geometryIn + "[0]";
			case TESSELATION_CONTROL -> "iris_entityInfo[gl_InvocationID]";
			case TESSELATION_EVAL -> "iris_entityInfoTCS[0]";
			default -> "iris_entityInfo";
		};
		final StringBuilder assignments = new StringBuilder();
		for (int i = 0; i < ID_NAMES.length; i++) {
			final String name = ID_NAMES[i];
			if (!transformer.containsCall(name)) continue;
			final GLSLParser.Typeless_declarationContext global = GlslAstHelpers.topLevelDeclarator(transformer, name);
			if (global != null) {
				if (!isUniform(global)) continue;
				GlslAstHelpers.removeDeclarator(transformer, global);
			}
			transformer.injectVariable("int " + name + ";");
			assignments.append(name).append(" = ").append(info).append(ID_COMPONENTS[i]).append("; ");
		}
		if (type != ShaderType.VERTEX && assignments.length() > 0) {
			transformer.prependMain("{ " + assignments + "}");
		}

		switch (type) {
			case VERTEX -> {
				transformer.injectVariable("flat out ivec3 iris_entityInfo;");
				transformer.prependMain("{ " + vertexInfo + assignments + "}");
			}
			case TESSELATION_CONTROL -> {
				transformer.injectVariable("flat out ivec3 iris_entityInfoTCS[];");
				transformer.injectVariable("flat in ivec3 iris_entityInfo[];");
				transformer.prependMain("iris_entityInfoTCS[gl_InvocationID] = iris_entityInfo[gl_InvocationID];");
			}
			case TESSELATION_EVAL -> {
				transformer.injectVariable("flat out ivec3 iris_entityInfoTES;");
				transformer.injectVariable("flat in ivec3 iris_entityInfoTCS[];");
				transformer.prependMain("iris_entityInfoTES = iris_entityInfoTCS[0];");
			}
			case GEOMETRY -> {
				transformer.injectVariable("flat out ivec3 iris_entityInfoGS;");
				transformer.injectVariable("flat in ivec3 " + geometryIn + "[];");
				transformer.prependMain("iris_entityInfoGS = " + geometryIn + "[0];");
			}
			case FRAGMENT -> {
				if (transformer.containsCall("iris_entityInfo")) {
					transformer.injectVariable("flat in ivec3 iris_entityInfo;");
					if (hasGeometry) {
						transformer.rename("iris_entityInfo", "iris_entityInfoGS");
					} else if (hasTesselation) {
						transformer.rename("iris_entityInfo", "iris_entityInfoTES");
					}
				}
			}
			default -> {}
		}
	}

	public static void patchOverlayColor(Transformer transformer, AttributeParameters parameters) {
		if (!hasInstanceAttributes(parameters)) {
			injectUniformIfUndeclared(transformer, "entityColor", "uniform vec4 entityColor;");
			return;
		}

		removeIfDeclared(transformer, "entityColor");

		switch (parameters.type) {
			case VERTEX -> {
				transformer.injectVariable("out vec4 entityColor;");
				transformer.prependMain("{ entityColor = iris_InstOverlay; entityColor.rgb *= float(entityColor.a != 0.0); }");
			}
			case TESSELATION_CONTROL -> {
				transformer.replaceExpression("entityColor", "entityColor[gl_InvocationID]", GLSLParser::postfix_expression);
				transformer.injectVariable("patch out vec4 entityColorTCS;");
				transformer.injectVariable("in vec4 entityColor[];");
				transformer.prependMain("entityColorTCS = entityColor[gl_InvocationID];");
			}
			case TESSELATION_EVAL -> {
				transformer.replaceExpression("entityColor", "entityColorTCS", GLSLParser::postfix_expression);
				transformer.injectVariable("out vec4 entityColorTES;");
				transformer.injectVariable("patch in vec4 entityColorTCS;");
				transformer.prependMain("entityColorTES = entityColorTCS;");
			}
			case GEOMETRY -> {
				final String geometryIn = parameters.hasTesselation ? "entityColorTES" : "entityColor";
				transformer.replaceExpression("entityColor", geometryIn + "[0]", GLSLParser::postfix_expression);
				transformer.injectVariable("out vec4 entityColorGS;");
				transformer.injectVariable("in vec4 " + geometryIn + "[];");
				transformer.prependMain("entityColorGS = " + geometryIn + "[0];");
			}
			case FRAGMENT -> {
				if (transformer.containsCall("entityColor")) {
					transformer.injectVariable("in vec4 entityColor;");
					if (parameters.hasGeometry) {
						transformer.rename("entityColor", "entityColorGS");
					} else if (parameters.hasTesselation) {
						transformer.rename("entityColor", "entityColorTES");
					}
				}
			}
			default -> {}
		}
	}

	private static boolean isUniform(GLSLParser.Typeless_declarationContext declarator) {
		final ParserRuleContext parent = declarator.getParent();
		final GLSLParser.Init_declarator_listContext list = (GLSLParser.Init_declarator_listContext)
			(parent instanceof GLSLParser.Single_declarationContext ? parent.getParent() : parent);
		return ShaderIndex.hasStorageQualifier(list.single_declaration().fully_specified_type().type_qualifier(), "uniform");
	}

	private static boolean hasInstanceAttributes(AttributeParameters parameters) {
		return parameters.instancing.hasInstanceHead();
	}

	private static void injectUniformIfUndeclared(Transformer transformer, String name, String declaration) {
		if (transformer.containsCall(name) && !transformer.hasVariable(name)) {
			transformer.injectVariable(declaration);
		}
	}

	private static void removeIfDeclared(Transformer transformer, String name) {
		if (transformer.hasVariable(name)) {
			transformer.removeVariable(name);
		}
	}
}
