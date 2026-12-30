package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.rendering.celeritas.TerrainDepthPrepass;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.Token;
import org.antlr.v4.runtime.tree.ParseTree;
import org.antlr.v4.runtime.tree.TerminalNode;
import org.jetbrains.annotations.Nullable;
import org.taumc.glsl.ShaderParser;
import org.taumc.glsl.grammar.GLSLLexer;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Gives a shader pack's terrain program a depth-only path, so the terrain depth prepass works without the pack knowing.
 *
 * <p>Input is the terrain program after {@link CeleritasTransformer}. The pack's own code is left untouched. A copy of
 * its fragment {@code main} is added, in which the colour outputs are plain local variables, and the real {@code main}
 * starts with {@code if (angelica_terrainPrepass == 1) { copy(); return; }}. In the copy nothing reads the colours, so
 * the driver's compiler drops everything except what decides whether the pixel is kept: the pack's own
 * {@code discard}s and Angelica's alpha test.
 *
 * <p>Both steps are one program with one vertex shader. That is what makes the second draw's depth test EQUAL safe:
 * positions come from the same shader with the same uniforms, not from two compiles that may round differently. The
 * vertex shader also gets {@code invariant gl_Position}, so the driver may not vary it between the two draws either.
 *
 * <p>A pack with its own hand-written prepass ({@code uniform int nhTerrainPrepass}) gets that fixed to 0 here, so its
 * own path is compiled out and can't disagree with this one about which pixels are kept.
 *
 * <p>{@link #inject} refuses, with a reason, whenever drawing depth first could change the picture or could not help.
 */
public final class TerrainPrepassInjector {

    /** 0 = normal, 1 = depth-only draw, 2 = colour draw on the stored depth. */
    public static final String UNIFORM = "angelica_terrainPrepass";

    private static final String COPY_PREFIX = "angelica_dp_";
    private static final String ALPHA_TEST = "iris_alphaTestPass";
    private static final String DEPTH_ALPHA_TEST = "angelica_dpAlphaTestPass";

    /**
     * The compiler may round the alpha differently in the two paths. A pixel kept by the depth draw but dropped by the
     * colour draw would be a hole, so the depth draw drops alphas this close above the cutoff. The surface behind is
     * then drawn there, in both draws. 1/65536 is 0.4% of one 8-bit alpha step.
     */
    private static final String DEPTH_ALPHA_FUNCTION =
        "bool " + DEPTH_ALPHA_TEST + "(float a) { "
            + "return " + ALPHA_TEST + "((iris_currentAlphaFunc == 4 || iris_currentAlphaFunc == 6) ? a - 1.52587890625e-5 : a); }\n";

    /** The dhDepthTex names show the main depth texture while Distant Horizons has none of its own (DHCompat). */
    private static final Set<String> LIVE_DEPTH_SAMPLERS = Set.of("depthtex0", "gdepthtex", "dhDepthTex", "dhDepthTex0", "dhDepthTex1");

    private static final Map<String, Integer> LEGACY_COLOR_SAMPLERS = Map.of(
        "gcolor", 0, "gdepth", 1, "gnormal", 2, "composite", 3, "gaux1", 4, "gaux2", 5, "gaux3", 6, "gaux4", 7);

    /** GLSL's own functions that write through an argument. Those that write through an image or atomic are matched by name. */
    private static final Set<String> BUILTINS_WITH_OUT_PARAMETERS = Set.of("modf", "frexp", "uaddCarry", "usubBorrow", "umulExtended", "imulExtended");

    /** Either both sources, or only a reason why there are none. */
    public record Result(@Nullable String vertex, @Nullable String fragment, @Nullable String refusal) {
        static Result refuse(String why) {
            return new Result(null, null, why);
        }
    }

    private TerrainPrepassInjector() {}

    public static Result inject(@Nullable String vertex, @Nullable String geometry, @Nullable String fragment, int[] drawBuffers) {
        if (vertex == null || fragment == null) return Result.refuse("the pack has no terrain program for this layer");
        if (geometry != null) return Result.refuse("the pack's terrain uses a geometry shader");

        if (hidesCode(vertex, false) || hidesCode(fragment, true)) return Result.refuse("the pack's terrain shader still has preprocessor code that can't be checked");

        final Stage vsh = new Stage(vertex);
        final String vertexProblem = vsh.sideEffect("vertex");
        if (vertexProblem != null) return Result.refuse(vertexProblem);
        final String vertexRead = vsh.liveTargetRead(drawBuffers);
        if (vertexRead != null) return Result.refuse(vertexRead);

        final Stage fsh = new Stage(fragment);
        if (fsh.main == null) return Result.refuse("the fragment shader has no main()");
        final String fragmentProblem = fsh.sideEffect("fragment");
        if (fragmentProblem != null) return Result.refuse(fragmentProblem);
        if (fsh.reachableTokens.contains("gl_FragDepth")) return Result.refuse("the pack writes its own terrain depth (gl_FragDepth), so hidden pixels can't be skipped early");
        if (fsh.reachableTokens.contains("gl_SampleMask")) return Result.refuse("the pack writes gl_SampleMask");
        if (fsh.earlyFragmentTests) return Result.refuse("the pack forces early_fragment_tests, so its cut-out pixels write depth too");
        final String fragmentRead = fsh.liveTargetRead(drawBuffers);
        if (fragmentRead != null) return Result.refuse(fragmentRead);

        return new Result(vsh.withInvariantPosition(), fsh.withDepthPath(), null);
    }

    /**
     * Packs arrive preprocessed, so macros and conditions are only expected in the vertex shader, from Angelica's own
     * vertex header. Text after one is invisible to the parser. Characters outside the basic plane would shift offsets.
     */
    private static boolean hidesCode(String source, boolean anyDirective) {
        for (int i = 0; i < source.length(); i++) {
            if (Character.isSurrogate(source.charAt(i))) return true;
        }
        for (final String line : source.split("\\R")) {
            final String text = line.trim().replaceFirst("^#\\s+", "#");
            if (!text.startsWith("#define") && !text.startsWith("#if") && !text.startsWith("#el")) continue;
            if (anyDirective || text.contains("image") || text.contains("atomic")) return true;
        }
        return false;
    }

    private record Output(String type, String array) {}

    private static final class Stage {
        private final String source;
        private final Map<String, List<GLSLParser.Function_definitionContext>> functions = new LinkedHashMap<>();
        private final Map<String, Output> outputs = new LinkedHashMap<>();
        private final Set<String> writableBufferNames = new HashSet<>();
        private final Set<String> functionsWithOutParameters = new HashSet<>(BUILTINS_WITH_OUT_PARAMETERS);
        private final Set<String> reachable = new LinkedHashSet<>();
        private final Set<String> reachableTokens = new HashSet<>();
        private final List<ParseTree> reachableTrees = new ArrayList<>();
        private boolean earlyFragmentTests;
        private boolean declaresInvariantPosition;
        private @Nullable GLSLParser.External_declarationContext ownPrepassUniform;
        private int firstDeclaration = -1;
        private @Nullable GLSLParser.Function_definitionContext main;

        Stage(String source) {
            this.source = source;
            final GLSLParser.Translation_unitContext tree = ShaderParser.parseShader(source).full();
            final List<ParseTree> globals = new ArrayList<>();
            for (final var external : tree.external_declaration()) {
                if (firstDeclaration < 0) firstDeclaration = start(external);
                final String compact = external.getText();
                if (compact.equals("invariantgl_Position;")) declaresInvariantPosition = true;
                if (compact.equals("uniformint" + TerrainDepthPrepass.UNIFORM + ";")) ownPrepassUniform = external;
                final var function = external.function_definition();
                if (function != null) {
                    final String name = function.function_prototype().IDENTIFIER().getText();
                    functions.computeIfAbsent(name, k -> new ArrayList<>()).add(function);
                    if (name.equals("main")) main = function;
                    final var parameters = function.function_prototype().function_parameters();
                    if (parameters != null && (hasToken(parameters, GLSLLexer.OUT) || hasToken(parameters, GLSLLexer.INOUT))) {
                        functionsWithOutParameters.add(name);
                    }
                } else if (external.declaration() != null) {
                    globals.add(external.declaration());
                    readGlobal(external.declaration());
                }
            }

            // Everything main can reach, plus the functions that global initializers call.
            final Deque<String> open = new ArrayDeque<>();
            open.add("main");
            for (final ParseTree global : globals) {
                if (GlslAstHelpers.collectAll(global, GLSLParser.InitializerContext.class).isEmpty()) continue;
                reachableTrees.add(global);
                for (final TerminalNode token : tokens(global)) {
                    reachableTokens.add(token.getText());
                    if (functions.containsKey(token.getText())) open.add(token.getText());
                }
            }
            while (!open.isEmpty()) {
                final String name = open.poll();
                if (!reachable.add(name)) continue;
                for (final var function : functions.getOrDefault(name, List.of())) {
                    reachableTrees.add(function);
                    for (final TerminalNode token : tokens(function)) {
                        reachableTokens.add(token.getText());
                        if (functions.containsKey(token.getText())) open.add(token.getText());
                    }
                }
            }
        }

        private void readGlobal(GLSLParser.DeclarationContext declaration) {
            if (hasText(declaration, "early_fragment_tests")) earlyFragmentTests = true;

            if (declaration.LEFT_BRACE() != null) {
                if (hasToken(declaration.type_qualifier(), GLSLLexer.BUFFER) && !hasToken(declaration.type_qualifier(), GLSLLexer.READONLY)) {
                    declaration.IDENTIFIER().forEach(id -> writableBufferNames.add(id.getText()));
                    for (final TerminalNode token : tokens(declaration.struct_declaration_list())) {
                        if (token.getSymbol().getType() == GLSLLexer.IDENTIFIER) writableBufferNames.add(token.getText());
                    }
                }
                return;
            }

            final var list = declaration.init_declarator_list();
            if (list == null) return;
            final var first = list.single_declaration();
            if (first == null || !hasToken(first.fully_specified_type().type_qualifier(), GLSLLexer.OUT)) return;
            final String type = text(first.fully_specified_type().type_specifier());
            for (final var declared : GlslAstHelpers.collectAll(list, GLSLParser.Typeless_declarationContext.class)) {
                outputs.put(declared.IDENTIFIER().getText(), new Output(type, declared.array_specifier() == null ? "" : text(declared.array_specifier())));
            }
        }

        /** Anything the stage writes besides its outputs. Such writes would happen a different number of times. */
        @Nullable String sideEffect(String stageName) {
            for (final String token : reachableTokens) {
                if (token.equals("imageStore") || token.startsWith("imageAtomic")) return "the pack's terrain " + stageName + " shader writes to an image (" + token + ")";
                if (token.startsWith("atomic")) return "the pack's terrain " + stageName + " shader uses atomics (" + token + ")";
            }
            if (writableBufferNames.isEmpty()) return null;
            for (final ParseTree tree : reachableTrees) {
                for (final var assignment : GlslAstHelpers.collectAll(tree, GLSLParser.Assignment_expressionContext.class)) {
                    if (assignment.assignment_operator() != null && writableBufferNames.contains(firstToken(assignment.unary_expression()))) return bufferWrite(stageName);
                }
                for (final var expression : GlslAstHelpers.collectAll(tree, GLSLParser.Unary_expressionContext.class)) {
                    if ((expression.INC_OP() != null || expression.DEC_OP() != null) && mentionsBuffer(expression)) return bufferWrite(stageName);
                }
                for (final var expression : GlslAstHelpers.collectAll(tree, GLSLParser.Postfix_expressionContext.class)) {
                    if ((expression.INC_OP() != null || expression.DEC_OP() != null) && mentionsBuffer(expression)) return bufferWrite(stageName);
                    final String call = GlslAstHelpers.extractCallName(expression);
                    if (call != null && functionsWithOutParameters.contains(call) && mentionsBuffer(expression.function_call_parameters())) return bufferWrite(stageName);
                }
            }
            return null;
        }

        private static String bufferWrite(String stageName) {
            return "the pack's terrain " + stageName + " shader writes to a storage buffer";
        }

        private boolean mentionsBuffer(ParseTree tree) {
            for (final TerminalNode token : tokens(tree)) {
                if (writableBufferNames.contains(token.getText())) return true;
            }
            return false;
        }

        /** Reads of the pictures being drawn into: what they hold mid-pass depends on the drawing order. */
        @Nullable String liveTargetRead(int[] drawBuffers) {
            for (final String token : reachableTokens) {
                if (LIVE_DEPTH_SAMPLERS.contains(token)) return "the pack reads the depth buffer (" + token + ") while drawing terrain";
                final int target = colorTarget(token);
                // World programs can't sample colortex0-3 (IrisSamplers.addRenderTargetSamplers); images have no such limit.
                if (target < 0 || target < 4 && !token.startsWith("colorimg")) continue;
                for (final int drawn : drawBuffers) {
                    if (drawn == target) return "the pack reads " + token + " while drawing terrain into it";
                }
            }
            return null;
        }

        private static int colorTarget(String name) {
            final Integer legacy = LEGACY_COLOR_SAMPLERS.get(name);
            if (legacy != null) return legacy;
            final int prefix = name.startsWith("colortex") ? 8 : name.startsWith("colorimg") ? 8 : 0;
            if (prefix == 0 || name.length() == prefix || name.length() > prefix + 2) return -1;
            int number = 0;
            for (int i = prefix; i < name.length(); i++) {
                final char c = name.charAt(i);
                if (c < '0' || c > '9') return -1;
                number = number * 10 + c - '0';
            }
            return number;
        }

        String withInvariantPosition() {
            if (declaresInvariantPosition) return source;
            return source.substring(0, firstDeclaration) + "invariant gl_Position;\n" + source.substring(firstDeclaration);
        }

        String withDepthPath() {
            // Functions that touch an output, directly or through a call, need a copy as well.
            final Set<String> copied = new LinkedHashSet<>();
            boolean grew;
            do {
                grew = false;
                for (final String name : reachable) {
                    if (copied.contains(name) || name.equals("main")) continue;
                    for (final var function : functions.getOrDefault(name, List.of())) {
                        for (final TerminalNode token : tokens(function)) {
                            if (outputs.containsKey(token.getText()) || copied.contains(token.getText())) {
                                grew |= copied.add(name);
                                break;
                            }
                        }
                    }
                }
            } while (grew);

            final Set<String> renamed = new HashSet<>(copied);
            renamed.addAll(outputs.keySet());

            final StringBuilder outputDeclarations = new StringBuilder();
            outputs.forEach((name, output) -> outputDeclarations.append(output.type).append(' ').append(COPY_PREFIX).append(name).append(output.array).append("; "));

            // The copies go last, where everything the pack declares anywhere in the file is known.
            final StringBuilder copies = new StringBuilder("\n");
            if (functions.containsKey(ALPHA_TEST)) copies.append(DEPTH_ALPHA_FUNCTION);
            if (!copied.isEmpty()) copies.append(outputDeclarations).append('\n');
            for (final String name : copied) {
                for (final var function : functions.get(name)) copies.append(copy(function.function_prototype(), renamed)).append(";\n");
            }
            for (final String name : copied) {
                for (final var function : functions.get(name)) copies.append(copy(function, renamed)).append('\n');
            }
            copies.append("void ").append(COPY_PREFIX).append("main() {\n");
            if (copied.isEmpty()) copies.append(outputDeclarations).append('\n');
            final var body = main.compound_statement_no_new_scope();
            final int bodyStart = start(body);
            copies.append(copy(body, renamed).substring(1)).append('\n');

            final String withCall = source.substring(0, start(main))
                + "uniform int " + UNIFORM + ";\nvoid " + COPY_PREFIX + "main();\n"
                + source.substring(start(main), bodyStart + 1)
                + "\nif (" + UNIFORM + " == 1) { " + COPY_PREFIX + "main(); return; }\n"
                + source.substring(bodyStart + 1) + copies;
            if (ownPrepassUniform == null) return withCall;
            // Declared before main uses it, so its offsets still hold in the new text.
            return withCall.substring(0, start(ownPrepassUniform)) + "const int " + TerrainDepthPrepass.UNIFORM + " = 0;"
                + withCall.substring(ownPrepassUniform.getStop().getStopIndex() + 1);
        }

        private String copy(ParserRuleContext tree, Set<String> renamed) {
            final StringBuilder out = new StringBuilder();
            int from = start(tree);
            int previousType = Token.EOF;
            for (final TerminalNode node : tokens(tree)) {
                final Token token = node.getSymbol();
                final String text = token.getText();
                // After a dot it's a struct member or a swizzle that happens to share the name.
                if (token.getType() == GLSLLexer.IDENTIFIER && previousType != GLSLLexer.DOT) {
                    final String replacement = renamed.contains(text) ? COPY_PREFIX + text : text.equals(ALPHA_TEST) ? DEPTH_ALPHA_TEST : null;
                    if (replacement != null) {
                        out.append(source, from, token.getStartIndex()).append(replacement);
                        from = token.getStopIndex() + 1;
                    }
                }
                previousType = token.getType();
            }
            return out.append(source, from, tree.getStop().getStopIndex() + 1).toString();
        }

        private String text(ParserRuleContext tree) {
            return source.substring(start(tree), tree.getStop().getStopIndex() + 1);
        }

        private static int start(ParserRuleContext tree) {
            return tree.getStart().getStartIndex();
        }

        private static List<TerminalNode> tokens(@Nullable ParseTree tree) {
            return tree == null ? List.of() : GlslAstHelpers.collectAll(tree, TerminalNode.class);
        }

        private static String firstToken(ParseTree tree) {
            for (final TerminalNode token : tokens(tree)) {
                if (token.getSymbol().getType() == GLSLLexer.IDENTIFIER) return token.getText();
            }
            return "";
        }

        private static boolean hasToken(@Nullable ParseTree tree, int type) {
            for (final TerminalNode token : tokens(tree)) {
                if (token.getSymbol().getType() == type) return true;
            }
            return false;
        }

        private static boolean hasText(ParseTree tree, String text) {
            for (final TerminalNode token : tokens(tree)) {
                if (token.getText().equals(text)) return true;
            }
            return false;
        }
    }
}
