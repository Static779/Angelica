package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.recording.CompiledDisplayList;
import com.gtnewhorizons.angelica.glsm.recording.GLCommand;
import com.gtnewhorizons.angelica.glsm.recording.support.DisplayListTestFixture;
import it.unimi.dsi.fastutil.ints.IntList;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL11;

import static com.gtnewhorizons.angelica.glsm.GlTestSupport.floats;
import static com.gtnewhorizons.angelica.util.GLSMUtil.verifyLightState;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * GL transforms a light position by the modelview current at the glLight call. Inside a display list, scale/rotate
 * are held back (collapsed) until a barrier, so glLight(GL_POSITION) must flush them first. Pattern from
 * RenderHelper.enableStandardItemLighting called after push/scale/rotate inside a list.
 */
class DisplayListLightTransformTest extends DisplayListTestFixture {

    private static final float[] RAW_POSITION = { 1f, 0f, 0f, 0f };

    @BeforeEach
    @AfterEach
    void resetState() {
        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
        GLSMMatrices.glLoadIdentity();
        GLSMLighting.glLight(GL11.GL_LIGHT0, GL11.GL_POSITION, floats(0f, 0f, 1f, 0f));
    }

    private static float[] expectedEyePosition() {
        final Matrix4f mv = new Matrix4f()
            .scale(2f, 2f, 2f)
            .rotate((float) Math.toRadians(90f), 0f, 1f, 0f);
        final Vector4f v = mv.transform(new Vector4f(RAW_POSITION[0], RAW_POSITION[1], RAW_POSITION[2], RAW_POSITION[3]));
        return new float[] { v.x, v.y, v.z, v.w };
    }

    @ParameterizedTest
    @ValueSource(ints = { GL11.GL_COMPILE, GL11.GL_COMPILE_AND_EXECUTE })
    void lightPositionAfterScaleRotateInListUsesThoseTransforms(int compileMode) {
        final int list = newList();
        GLSMDraws.glNewList(list, compileMode);
        GLSMMatrices.glPushMatrix();
        GLSMMatrices.glScalef(2f, 2f, 2f);
        GLSMMatrices.glRotatef(90f, 0f, 1f, 0f);
        GLSMLighting.glLight(GL11.GL_LIGHT0, GL11.GL_POSITION, floats(RAW_POSITION));
        GLSMMatrices.glPopMatrix();
        GLSMDraws.glEndList();

        if (compileMode == GL11.GL_COMPILE_AND_EXECUTE) {
            // The live frame that compiled the list must already have placed the light with scale + rotate.
            verifyLightState(GL11.GL_LIGHT0, GL11.GL_POSITION, expectedEyePosition(), "live COMPILE_AND_EXECUTE light position");
        }

        // Recorded order: the transform must reach the list between the push and the light command.
        final CompiledDisplayList compiled = DisplayListManager.getDisplayList(list);
        assertNotNull(compiled, "display list should be compiled");
        final IntList ops = compiled.getCommandOpcodes();
        final int push = ops.indexOf(GLCommand.PUSH_MATRIX);
        final int light = ops.indexOf(GLCommand.LIGHT);
        assertTrue(push >= 0 && light > push, "expected PUSH_MATRIX before LIGHT, got " + ops);
        boolean transformBeforeLight = false;
        for (int i = push + 1; i < light; i++) {
            final int op = ops.getInt(i);
            if (op == GLCommand.MULT_MATRIX || op == GLCommand.SCALE) {
                transformBeforeLight = true;
                break;
            }
        }
        assertTrue(transformBeforeLight, "scale/rotate must be recorded before the light command, got " + ops);

        // Replay from identity: the light lands where GL would put it.
        GLSMMatrices.glLoadIdentity();
        GLSMLighting.glLight(GL11.GL_LIGHT0, GL11.GL_POSITION, floats(0f, 0f, 1f, 0f));
        GLSMDraws.glCallList(list);
        verifyLightState(GL11.GL_LIGHT0, GL11.GL_POSITION, expectedEyePosition(), "replayed light position");
    }
}
