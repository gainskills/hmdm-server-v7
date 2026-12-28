package com.hmdm.rest.resource;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class UpdateFileTest {
    @Test
    void failedUpdatePreservesPreviousWarAndRemovesStagingFile(@TempDir Path root) throws Exception {
        var target = Files.writeString(root.resolve("update.war"), "old");
        var broken = new InputStream() {
            public int read() throws IOException { throw new IOException("reset"); }
        };
        assertThrows(IOException.class, () -> UpdateResource.writeUpdateFile(broken, target.toFile()));
        assertEquals("old", Files.readString(target));
        try (var files = Files.list(root)) {
            assertEquals(1, files.count());
        }
        UpdateResource.writeUpdateFile(new ByteArrayInputStream(new byte[]{42}), target.toFile());
        assertArrayEquals(new byte[]{42}, Files.readAllBytes(target));
    }
}
