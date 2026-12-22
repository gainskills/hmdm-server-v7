package com.hmdm.rest.resource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

import com.hmdm.persistence.ApplicationDAO;
import com.hmdm.persistence.CustomerDAO;
import com.hmdm.persistence.UploadedFileDAO;
import com.hmdm.persistence.domain.*;
import com.hmdm.security.SecurityContext;
import com.hmdm.rest.filter.PublicIPFilter;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.ws.rs.core.StreamingOutput;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import com.hmdm.util.FileUtil;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DownloadFileContainmentTest {
    @TempDir
    Path directory;

    @Test
    void rejectsTraversalIncludingSiblingWithSamePrefix() throws Exception {
        Path root = Files.createDirectory(directory.resolve("files"));
        Files.writeString(directory.resolve("secret.txt"), "secret");
        Path sibling = Files.createDirectory(directory.resolve("files-other"));
        Files.writeString(sibling.resolve("secret.txt"), "secret");
        assertDownload(root, "../secret.txt", false);
        assertDownload(root, "../files-other/secret.txt", false);
    }

    @Test
    void rejectsSymlinksToFilesAndDirectoriesOutsideRoot() throws Exception {
        Path root = Files.createDirectory(directory.resolve("files"));
        Path secret = Files.writeString(directory.resolve("secret.txt"), "secret");
        Files.createSymbolicLink(root.resolve("escape.txt"), secret);
        Files.createSymbolicLink(root.resolve("escape-dir"), directory);
        assertDownload(root, "escape.txt", false);
        assertDownload(root, "escape-dir/secret.txt", false);
    }

    @Test
    void allowsNestedFilesAndLiteralUrlCharactersWithSymlinkedStorageRoot() throws Exception {
        Path root = Files.createDirectory(directory.resolve("files"));
        Files.createDirectory(root.resolve("tenant"));
        Path alias = Files.createSymbolicLink(directory.resolve("storage"), root);
        for (String name : List.of("a+b.txt", "a b.txt", "100%.txt", "literal%20.txt")) {
            Files.writeString(root.resolve("tenant").resolve(name), "content");
            assertDownload(alias, "tenant/" + name, true);
            Files.delete(root.resolve("tenant").resolve(name));
        }
    }

    @Test
    void missingFilesAndDirectoriesReturnNotFound() throws Exception {
        Path root = Files.createDirectory(directory.resolve("files"));
        Files.createDirectory(root.resolve("tenant"));
        assertDownload(root, "missing.txt", false);
        assertDownload(root, "tenant", false);
    }

    static jakarta.ws.rs.core.Response download(Path root, String subdir, String path, boolean permitted,
                                               UploadedFile upload) throws Exception {
        var customers = mock(CustomerDAO.class);
        var customer = new Customer();
        customer.setFilesDir(subdir);
        when(customers.findById(7)).thenReturn(customer);
        var uploads = mock(UploadedFileDAO.class);
        when(uploads.getByPath(7, path)).thenReturn(upload);
        var files = new FilesResource(root.toString(), "", customers, null, null, null, uploads,
                null, null, null, null);
        var user = new User();
        var role = new UserRole();
        var permission = new UserRolePermission();
        permission.setName("files");
        role.setPermissions(permitted ? List.of(permission) : List.of());
        user.setCustomerId(7);
        user.setUserRole(role);
        SecurityContext.init(user);
        try {
            return files.downloadFile(path);
        } finally {
            SecurityContext.release();
        }
    }

    @Test
    void privateDownloadsRequirePermissionAndLocalCustomerRecord() throws Exception {
        Files.writeString(directory.resolve("file"), "global");
        Files.writeString(Files.createDirectory(directory.resolve("customer")).resolve("file"), "mine");
        var upload = new UploadedFile();
        assertEquals(403, download(directory, "customer", "file", false, upload).getStatus());
        assertEquals(404, download(directory, "customer", "file", true, null).getStatus());
        assertEquals(404, download(directory, "customer", "../file", true, upload).getStatus());
        try (var response = download(directory, "customer", "file", true, upload)) {
            var output = new ByteArrayOutputStream();
            ((StreamingOutput) response.getEntity()).write(output);
            assertEquals("mine", output.toString(StandardCharsets.UTF_8));
        }
        upload.setExternal(true);
        assertEquals(404, download(directory, "customer", "file", true, upload).getStatus());
    }

    @Test
    void rejectsInvalidPathsAndMalformedEscapes() throws Exception {
        org.junit.jupiter.api.Assertions.assertNull(FileUtil.resolveDownloadFile(null, "file"));
        org.junit.jupiter.api.Assertions.assertNull(FileUtil.resolveDownloadFile(directory.toString(), null));
        org.junit.jupiter.api.Assertions.assertNull(FileUtil.resolveDownloadFile(directory.toString(), "bad\0name"));
        var request = mock(HttpServletRequest.class);
        var response = mock(HttpServletResponse.class);
        when(request.getRequestURI()).thenReturn("/files/bad%xx");
        new DownloadFilesServlet(mock(ApplicationDAO.class), mock(PublicIPFilter.class), directory.toString(), false, "")
                .doGet(request, response);
        verify(response).sendError(400);
    }

    private void assertDownload(Path root, String path, boolean allowed) throws Exception {
        try (var response = download(root, "", path, true, new UploadedFile())) {
            assertEquals(allowed ? 200 : 404, response.getStatus(), path);
            if (allowed) {
                var output = new ByteArrayOutputStream();
                ((StreamingOutput) response.getEntity()).write(output);
                assertEquals("content", output.toString(StandardCharsets.UTF_8));
            }
        }

        assertPublicDownload(root, path, allowed);
    }

    @Test
    void legacyPrivateInstallationUrlsCanStillDownloadApks() throws Exception {
        Files.writeString(directory.resolve("app.apk"), "content");
        assertPublicDownload(directory, "/app.apk", true);
        assertPublicDownload(directory, "/../outside.apk", false);
    }

    private void assertPublicDownload(Path root, String path, boolean allowed) throws Exception {
        PublicIPFilter filter = mock(PublicIPFilter.class);
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpServletResponse response = mock(HttpServletResponse.class);
        when(filter.match(request)).thenReturn(true);
        when(request.getRequestURI()).thenReturn(new URI(null, null, "/files/" + path, null).getRawPath());
        when(request.getDateHeader("If-Modified-Since")).thenReturn(-1L);
        var output = new ByteArrayOutputStream();
        if (allowed) {
            when(response.getOutputStream()).thenReturn(new ServletOutputStream() {
                public boolean isReady() { return true; }
                public void setWriteListener(WriteListener listener) {}
                public void write(int value) { output.write(value); }
            });
        } else {
            // Containment must be enforced before the partial-content branch, too.
            when(request.getHeader("Range")).thenReturn("bytes=0-5");
        }
        new DownloadFilesServlet(mock(ApplicationDAO.class), filter, root.toString(), false, "")
                .doGet(request, response);
        if (allowed) {
            verify(response, never()).sendError(anyInt());
            assertEquals("content", output.toString(StandardCharsets.UTF_8));
        } else {
            verify(response).sendError(404);
            verify(response, never()).getOutputStream();
        }
    }
}
