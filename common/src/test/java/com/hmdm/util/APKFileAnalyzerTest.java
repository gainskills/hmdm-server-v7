package com.hmdm.util;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

public class APKFileAnalyzerTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private final APKFileAnalyzer analyzer = new APKFileAnalyzer("unused");

    @Test
    public void preservesUtf8ManifestMetadata() throws Exception {
        Path archive = archive("manifest.json", """
                {"package_name":"example.app","version_name":"1.2","version_code":12,"name":"Café"}
                """);
        var details = analyzer.analyzeFile(archive.toString());
        assertEquals("example.app", details.getPkg());
        assertEquals("1.2", details.getVersion());
        assertEquals(12, details.getVersionCode());
        assertEquals("Café", details.getName());
    }

    @Test
    public void retainsErrorsForMissingAndMalformedManifests() throws Exception {
        for (Path archive : new Path[]{archive("other.json", "{}"), archive("manifest.json", "{")}) {
            var failure = assertThrows(APKFileAnalyzerException.class, () -> analyzer.analyzeFile(archive.toString()));
            assertEquals("Unexpected error while analyzing XAPK-file", failure.getMessage());
            assertNotNull(failure.getCause());
        }
    }

    @Test
    public void closesArchiveWhenCompressedManifestCannotBeRead() throws Exception {
        assumeTrue(Files.isDirectory(Path.of("/proc/self/fd")) || Files.isExecutable(Path.of("/usr/sbin/lsof")));
        Path archive = archive("manifest.json", "{}".repeat(100));
        byte[] bytes = Files.readAllBytes(archive);
        // Local ZIP header: fixed 30 bytes, then filename and optional extra field.
        int nameLength = (bytes[26] & 255) | ((bytes[27] & 255) << 8);
        int extraLength = (bytes[28] & 255) | ((bytes[29] & 255) << 8);
        bytes[30 + nameLength + extraLength] = 7; // Invalid DEFLATE block type.
        Files.write(archive, bytes);
        long before = archiveDescriptors(archive);
        for (int i = 0; i < 3; i++) {
            var failure = assertThrows(APKFileAnalyzerException.class, () -> analyzer.analyzeFile(archive.toString()));
            assertTrue(failure.getCause() instanceof IOException);
        }
        assertEquals("Failed reads must release the archive descriptor", before, archiveDescriptors(archive));
    }

    private Path archive(String entry, String content) throws Exception {
        Path path = temporary.newFile("fixture-" + System.nanoTime() + ".xapk").toPath();
        try (var zip = new ZipOutputStream(Files.newOutputStream(path))) {
            zip.putNextEntry(new ZipEntry(entry));
            zip.write(content.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return path;
    }

    private long archiveDescriptors(Path archive) throws Exception {
        if (Files.isDirectory(Path.of("/proc/self/fd"))) {
            try (var descriptors = Files.list(Path.of("/proc/self/fd"))) {
                return descriptors.filter(fd -> {
                    try { return Files.isSameFile(fd, archive); }
                    catch (IOException ignored) { return false; }
                }).count();
            }
        }
        var process = new ProcessBuilder("/usr/sbin/lsof", "-a", "-p", Long.toString(ProcessHandle.current().pid()),
                "-Ff", "--", archive.toString()).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int exit = process.waitFor();
        assertTrue("lsof must complete successfully (or find no open descriptor)", exit == 0 || exit == 1);
        return output.lines().filter(line -> line.startsWith("f")).count();
    }
}
