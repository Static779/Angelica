package com.gtnewhorizons.angelica.rendering.tebake;

import net.minecraft.launchwrapper.Launch;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;

/**
 * Checks that a mod's method still makes the call a mixin of ours hooks into. A mixin that finds nothing to attach to
 * says nothing, and baking without its hook would show old icons or draw things twice, so it is checked before baking.
 */
final class CallSites {
    private CallSites() {}

    /** @param methods, calls names a method can have, in development and in the released game */
    static void require(String owner, List<String> methods, List<String> calls) throws ReflectiveOperationException {
        final byte[] bytes;
        try {
            bytes = Launch.classLoader.getClassBytes(owner);
        } catch (IOException e) {
            throw new ClassNotFoundException(owner, e);
        }
        if (bytes == null) throw new ClassNotFoundException(owner);
        if (!makesCall(bytes, methods, calls)) throw new NoSuchMethodException(owner + "." + methods.get(0) + " does not call " + calls.get(0));
    }

    static void require(String owner, String method, String... calls) throws ReflectiveOperationException {
        require(owner, List.of(method), Arrays.asList(calls));
    }

    static boolean makesCall(byte[] classBytes, List<String> methods, List<String> calls) {
        final boolean[] found = new boolean[1];
        new ClassReader(classBytes).accept(new ClassVisitor(Opcodes.ASM5) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc, String signature, String[] exceptions) {
                if (!methods.contains(name)) return null;
                return new MethodVisitor(Opcodes.ASM5) {
                    @Override
                    public void visitMethodInsn(int opcode, String owner, String called, String calledDesc, boolean isInterface) {
                        if (calls.contains(called)) found[0] = true;
                    }
                };
            }
        }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return found[0];
    }
}
