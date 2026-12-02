package com.ibm.jaxrpc.jsr109;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.servlet.Servlet;
import javax.xml.rpc.ServiceFactory;
import org.osgi.framework.Bundle;
import org.osgi.framework.Constants;
import org.osgi.framework.FrameworkUtil;

final class BindingCompiler {
    private static final String MAIN = "com.ibm.jaxrpc.build.jsr109.Jsr109War";

    private BindingCompiler() {
    }

    static String runtimeVersion() {
        Bundle rpc = FrameworkUtil.getBundle(ServiceFactory.class);
        Bundle servlet = FrameworkUtil.getBundle(Servlet.class);
        return rpc.getSymbolicName() + "/" + rpc.getVersion() + "/"
                + FrameworkUtil.getBundle(BindingCompiler.class).getVersion() + "/"
                + servlet.getSymbolicName() + "/" + servlet.getVersion() + "/"
                + System.getProperty("java.runtime.version");
    }

    static void compile(Path war, Path output, Path work) throws IOException, InterruptedException {
        Path javaHome = Paths.get(System.getProperty("java.home"));
        boolean java8 = "1.8".equals(System.getProperty("java.specification.version"));
        Path javacTools = javaHome.resolve("lib/tools.jar");
        if (java8 && !Files.isRegularFile(javacTools)) {
            javacTools = javaHome.resolve("../lib/tools.jar").normalize();
        }
        if (java8 && !Files.isRegularFile(javacTools)) {
            throw new IOException("Start Liberty with a Java 8 JDK so the JSR-109 compiler can use lib/tools.jar");
        }
        if (!java8 && !Files.isRegularFile(javaHome.resolve("bin/javac"))
                && !Files.isRegularFile(javaHome.resolve("bin/javac.exe"))) {
            throw new IOException("Start Liberty with a JDK so the JSR-109 compiler can use jdk.compiler");
        }

        Bundle companion = FrameworkUtil.getBundle(BindingCompiler.class);
        List<String> classpath = new ArrayList<>();
        Path adapter = work.resolve("jsr109-war.jar");
        copy(companion.getEntry("tools/jsr109-war.jar"), adapter);
        classpath.add(adapter.toString());

        // Stage libraries from the enabled JAX-RPC bundle for the isolated compiler.
        Bundle rpc = FrameworkUtil.getBundle(ServiceFactory.class);
        for (String item : rpc.getHeaders().get(Constants.BUNDLE_CLASSPATH).split(",")) {
            String entry = item.trim();
            if (entry.startsWith("lib/") && entry.endsWith(".jar")) {
                Path target = work.resolve(Paths.get(entry).getFileName());
                copy(rpc.getEntry(entry), target);
                classpath.add(target.toString());
            }
        }
        Path servlet = work.resolve("servlet-api.jar");
        writeServletApi(servlet);
        classpath.add(servlet.toString());
        if (java8) {
            classpath.add(javacTools.toString());
        }

        // The RI changes JAXP state while loading its mapping. A separate JVM
        // keeps that state and its application classes out of Liberty's JVM.
        Path log = work.resolve("compiler.log");
        String executable = File.separatorChar == '\\' ? "java.exe" : "java";
        Process compiler = new ProcessBuilder(javaHome.resolve("bin").resolve(executable).toString(),
                "-Djava.io.tmpdir=" + work, "-cp", String.join(File.pathSeparator, classpath),
                MAIN, war.toString(), output.toString())
                .directory(work.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            if (!compiler.waitFor(120, TimeUnit.SECONDS)) {
                throw new IOException("The JSR-109 compiler exceeded its 120-second startup limit");
            }
            if (compiler.exitValue() != 0) {
                try (InputStream input = Files.newInputStream(log)) {
                    byte[] message = new byte[16384];
                    int length = input.read(message);
                    throw new IOException("JSR-109 compiler exited with status " + compiler.exitValue()
                            + (length > 0 ? "\n" + new String(message, 0, length, StandardCharsets.UTF_8) : ""));
                }
            }
        } finally {
            if (compiler.isAlive()) {
                compiler.destroyForcibly();
                compiler.waitFor();
            }
        }
    }

    private static void writeServletApi(Path jar) throws IOException {
        // Use the namespace and Servlet version wired to this companion by Liberty.
        String packagePath = Servlet.class.getPackage().getName().replace('.', '/');
        Enumeration<URL> entries = FrameworkUtil.getBundle(Servlet.class).findEntries(packagePath, "*.class", true);
        if (entries == null) {
            throw new IOException("Liberty did not expose the active Servlet API to the JSR-109 compiler");
        }
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(jar))) {
            byte[] buffer = new byte[8192];
            while (entries.hasMoreElements()) {
                URL entry = entries.nextElement();
                String path = entry.getPath();
                zip.putNextEntry(new ZipEntry(path.startsWith("/") ? path.substring(1) : path));
                try (InputStream input = entry.openStream()) {
                    int length;
                    while ((length = input.read(buffer)) != -1) {
                        zip.write(buffer, 0, length);
                    }
                }
                zip.closeEntry();
            }
        }
    }

    private static void copy(URL source, Path target) throws IOException {
        if (source == null) {
            throw new IOException("Missing JSR-109 compiler resource " + target.getFileName());
        }
        try (InputStream input = source.openStream()) {
            Files.copy(input, target);
        }
    }
}
