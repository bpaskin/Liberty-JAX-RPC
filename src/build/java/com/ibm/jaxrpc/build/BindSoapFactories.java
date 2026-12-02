package com.ibm.jaxrpc.build;

import java.io.IOException;
import java.net.URI;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.Iterator;
import java.util.stream.Stream;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/** Routes the RI's no-argument SAAJ factory calls to its own provider. */
public final class BindSoapFactories {
    private static final String SOAP_PACKAGE = "javax/xml/soap/";
    private static final String FACTORIES = "com/ibm/jaxrpc/SoapFactories";

    private BindSoapFactories() {
    }

    public static void main(String[] args) throws IOException {
        Path input = Paths.get(args[0]);
        Path output = Paths.get(args[1]);
        Files.copy(input, output, StandardCopyOption.REPLACE_EXISTING);
        URI jar = URI.create("jar:" + output.toUri());
        int updates = 0;
        try (FileSystem archive = FileSystems.newFileSystem(jar, Collections.emptyMap());
             Stream<Path> entries = Files.walk(archive.getPath("/com/sun/xml/rpc"))) {
            Iterator<Path> classes = entries
                    .filter(path -> path.toString().endsWith(".class")).iterator();
            while (classes.hasNext()) {
                updates += bindFactories(classes.next());
            }
        }
        if (updates == 0) {
            throw new IOException("No JAX-RPC SOAP factory calls found in " + input);
        }
    }

    private static int bindFactories(Path path) throws IOException {
        ClassReader reader = new ClassReader(Files.readAllBytes(path));
        ClassWriter writer = new ClassWriter(reader, 0);
        FactoryCallVisitor visitor = new FactoryCallVisitor(writer);
        reader.accept(visitor, 0);
        if (visitor.updates != 0) {
            Files.write(path, writer.toByteArray());
        }
        return visitor.updates;
    }

    private static final class FactoryCallVisitor extends ClassVisitor {
        private int updates;

        private FactoryCallVisitor(ClassWriter writer) {
            super(Opcodes.ASM9, writer);
        }

        @Override
        public MethodVisitor visitMethod(int access, String name, String descriptor,
                                         String signature, String[] exceptions) {
            MethodVisitor method = super.visitMethod(access, name, descriptor, signature, exceptions);
            return new MethodVisitor(Opcodes.ASM9, method) {
                @Override
                public void visitMethodInsn(int opcode, String owner, String name,
                                            String descriptor, boolean isInterface) {
                    if (opcode == Opcodes.INVOKESTATIC && name.equals("newInstance")
                            && descriptor.equals("()L" + owner + ";")) {
                        if (owner.equals(SOAP_PACKAGE + "MessageFactory")) {
                            super.visitMethodInsn(opcode, FACTORIES, "newMessageFactory", descriptor, false);
                            updates++;
                            return;
                        }
                        if (owner.equals(SOAP_PACKAGE + "SOAPFactory")) {
                            super.visitMethodInsn(opcode, FACTORIES, "newSoapFactory", descriptor, false);
                            updates++;
                            return;
                        }
                    }
                    super.visitMethodInsn(opcode, owner, name, descriptor, isInterface);
                }
            };
        }
    }
}
