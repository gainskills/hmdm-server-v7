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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FilesRemovalTest {
    @TempDir Path root;

    @Test
    void removingAnAliasPreservesRegisteredContentUntilTheLastReferenceIsRemoved() throws Exception {
        Path target = Files.writeString(root.resolve("original"), "keep me");
        Files.createSymbolicLink(root.resolve("link"), target.getFileName());
        var customer = new Customer();
        customer.setId(10);
        var customers = mock(CustomerDAO.class);
        when(customers.findById(10)).thenReturn(customer);
        var files = mock(UploadedFileDAO.class);
        var original = stored("original");
        when(files.getById(1)).thenReturn(stored("link"), stored("/original"), original);
        when(files.getAll()).thenReturn(List.of(original), List.of());
        var resource = new FilesResource(root.toString(), "", customers, null, null, null, files, null,
                mock(ConfigurationFileDAO.class), mock(IconDAO.class), null);
        var permission = new UserRolePermission();
        permission.setName("edit_files");
        var role = new UserRole();
        role.setPermissions(List.of(permission));
        var user = new User();
        user.setCustomerId(10);
        user.setUserRole(role);
        var request = new FileView();
        request.setId(1);

        SecurityContext.init(user);
        try {
            assertEquals(ResponseStatus.OK, resource.removeFile(request).getStatus());
            assertTrue(Files.exists(target), "symbolic link removal must not delete its target");
            assertEquals(ResponseStatus.OK, resource.removeFile(request).getStatus());
            assertTrue(Files.exists(target), "legacy leading slash is another spelling of the same file");
            assertEquals(ResponseStatus.OK, resource.removeFile(request).getStatus());
            assertFalse(Files.exists(target), "last reference should remove the file");
        } finally {
            SecurityContext.release();
        }
    }

    private static UploadedFile stored(String path) {
        var file = new UploadedFile();
        file.setId(1);
        file.setFilePath(path);
        return file;
    }
}
