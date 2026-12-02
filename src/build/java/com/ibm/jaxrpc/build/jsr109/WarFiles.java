package com.ibm.jaxrpc.build.jsr109;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.Iterator;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

final class WarFiles {
    private WarFiles() {
    }

    static void extract(Path archive, Path directory) throws IOException {
        try (ZipFile zip = new ZipFile(archive.toFile())) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                Path path = directory.resolve(entry.getName()).normalize();
                if (!path.startsWith(directory) || entry.getName().startsWith("/") || entry.getName().contains("\\")) {
                    throw new IOException("Invalid WAR entry: " + entry.getName());
                }
                if (entry.isDirectory()) {
                    Files.createDirectories(path);
                } else {
                    Files.createDirectories(path.getParent());
                    try (InputStream input = zip.getInputStream(entry)) {
                        Files.copy(input, path);
                    }
                }
            }
        }
    }

    static void pack(Path directory, Path output) throws IOException {
        Files.createDirectories(output.getParent());
        Path temporary = Files.createTempFile(output.getParent(), ".jsr109-", ".war");
        try {
            try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(temporary));
                 Stream<Path> paths = Files.walk(directory)) {
                Iterator<Path> entries = paths.filter(Files::isRegularFile).sorted().iterator();
                while (entries.hasNext()) {
                    Path file = entries.next();
                    zip.putNextEntry(new ZipEntry(entryName(directory, file)));
                    Files.copy(file, zip);
                    zip.closeEntry();
                }
            }
            try {
                Files.move(temporary, output, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temporary, output, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    static String entryName(Path directory, Path file) {
        return directory.relativize(file).toString().replace(java.io.File.separatorChar, '/');
    }

    static void deleteTree(Path directory) throws IOException {
        try (Stream<Path> paths = Files.walk(directory)) {
            Iterator<Path> entries = paths.sorted(Comparator.reverseOrder()).iterator();
            while (entries.hasNext()) {
                Files.delete(entries.next());
            }
        }
    }
}
