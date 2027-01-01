package com.hmdm.rest.resource;

import com.hmdm.persistence.ConfigurationFileDAO;
import com.hmdm.persistence.CustomerDAO;
import com.hmdm.persistence.IconDAO;
import com.hmdm.persistence.UploadedFileDAO;
import com.hmdm.persistence.domain.Customer;
import com.hmdm.persistence.domain.UploadedFile;
import com.hmdm.persistence.domain.User;
import com.hmdm.persistence.domain.UserRole;
import com.hmdm.persistence.domain.UserRolePermission;
import com.hmdm.rest.json.Response.ResponseStatus;
import com.hmdm.rest.json.view.FileView;
import com.hmdm.security.SecurityContext;
import com.hmdm.util.FileUtil;
import org.apache.ibatis.exceptions.PersistenceException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FilesRemovalTest {
    @TempDir Path root;

    private final UploadedFileDAO files = mock(UploadedFileDAO.class);
    private FilesResource resource;

    @BeforeEach
    void setup() {
        var customer = new Customer();
        customer.setId(10);
        var customers = mock(CustomerDAO.class);
        when(customers.findById(10)).thenReturn(customer);
        resource = new FilesResource(root.toString(), "", customers, null, null, null, files, null,
                mock(ConfigurationFileDAO.class), mock(IconDAO.class), null);
        var permission = new UserRolePermission();
        permission.setName("edit_files");
        var role = new UserRole();
        role.setPermissions(List.of(permission));
        var user = new User();
        user.setCustomerId(10);
        user.setUserRole(role);
        SecurityContext.init(user);
    }

    @AfterEach
    void release() {
        SecurityContext.release();
    }

    @Test
    void removingAnAliasPreservesRegisteredContentUntilTheLastReferenceIsRemoved() throws Exception {
        Path target = Files.writeString(root.resolve("original"), "keep me");
        Files.createSymbolicLink(root.resolve("link"), target.getFileName());
        var original = stored("original");
        when(files.getById(1)).thenReturn(stored("link"), stored("/original"), original);
        when(files.getAll()).thenReturn(List.of(original), List.of());
        var request = new FileView();
        request.setId(1);

        assertEquals(ResponseStatus.OK, resource.removeFile(request).getStatus());
        assertTrue(Files.exists(target), "symbolic link removal must not delete its target");
        assertEquals(ResponseStatus.OK, resource.removeFile(request).getStatus());
        assertTrue(Files.exists(target), "legacy leading slash is another spelling of the same file");
        assertEquals(ResponseStatus.OK, resource.removeFile(request).getStatus());
        assertFalse(Files.exists(target), "last reference should remove the file");
    }

    @Test
    void replacingAndRenamingPreservesContentOnCollisionAndRollback() throws Exception {
        Path original = Files.writeString(root.resolve("original"), "old");
        Path taken = Files.writeString(root.resolve("taken"), "other");
        when(files.getById(1)).thenReturn(stored("original"));
        Path upload = Files.writeString(FileUtil.createTempFile("upload").toPath(), "new");
        try {
            var replacement = stored("taken");
            replacement.setTmpPath(upload.toString());
            assertEquals("error.duplicate.file", resource.updateFile(replacement).getMessage());
            assertEquals("other", Files.readString(taken));
            assertEquals("old", Files.readString(original));
            verify(files, never()).update(any());

            replacement.setFilePath("original");
            doThrow(new IllegalStateException()).doNothing().when(files).update(replacement);
            assertThrows(IllegalStateException.class, () -> resource.updateFile(replacement));
            assertEquals("old", Files.readString(original));

            replacement.setFilePath("renamed");
            assertEquals(ResponseStatus.OK, resource.updateFile(replacement).getStatus());
            assertEquals("new", Files.readString(root.resolve("renamed")));
            assertFalse(Files.exists(original));
            assertFalse(Files.exists(upload));
        } finally {
            Files.deleteIfExists(upload);
        }
    }

    @Test
    void failedReferenceLookupKeepsOldContentWithoutFailingCommittedReplacement() throws Exception {
        var original = Files.writeString(root.resolve("original"), "old");
        when(files.getById(1)).thenReturn(stored("original"));
        when(files.getAll()).thenThrow(new PersistenceException());
        var upload = Files.writeString(FileUtil.createTempFile("upload").toPath(), "new");
        var replacement = stored("renamed");
        replacement.setTmpPath(upload.toString());
        try {
            assertEquals(ResponseStatus.OK, resource.updateFile(replacement).getStatus());
            assertEquals("old", Files.readString(original));
            assertEquals("new", Files.readString(root.resolve("renamed")));
            assertFalse(Files.exists(upload));
        } finally {
            Files.deleteIfExists(upload);
        }
    }

    @Test
    void failedTempCleanupDoesNotReportCommittedReplacementAsFailed() throws Exception {
        var original = Files.writeString(root.resolve("original"), "old");
        when(files.getById(1)).thenReturn(stored("original"));
        var upload = Files.writeString(FileUtil.createTempFile("upload").toPath(), "new");
        var replacement = stored("original");
        replacement.setTmpPath(upload.toString());
        doAnswer(call -> {
            Files.delete(upload);
            Files.createDirectory(upload);
            Files.createFile(upload.resolve("busy"));
            return null;
        }).when(files).update(replacement);
        try {
            assertEquals(ResponseStatus.OK, resource.updateFile(replacement).getStatus());
            assertEquals("new", Files.readString(original));
        } finally {
            if (Files.isDirectory(upload)) Files.deleteIfExists(upload.resolve("busy"));
            Files.deleteIfExists(upload);
        }
    }

    private static UploadedFile stored(String path) {
        var file = new UploadedFile();
        file.setId(1);
        file.setFilePath(path);
        return file;
    }
}
