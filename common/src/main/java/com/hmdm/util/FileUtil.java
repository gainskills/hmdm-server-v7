/*
 *
 * Headwind MDM: Open Source Android MDM Software
 * https://h-mdm.com
 *
 * Copyright (C) 2019 Headwind Solutions LLC (https://h-mdm.com)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *       http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 */

package com.hmdm.util;

import com.hmdm.persistence.domain.Application;
import com.hmdm.persistence.domain.Customer;

import java.io.*;
import java.net.URL;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;

/**
 * <p>An utility class for managing the files on local file system.</p>
 *
 * @author isv
 */
public final class FileUtil {
    private static final String TEMP_FILE_DELIMITER = "1111111";

    /** A file in the files directory containing the path to the WAR to be installed by the update scripts. */
    public static final String WEB_MANIFEST_FILE_NAME = "hmdm_web_update_manifest.txt";

    /**
     * <p>Constructs new <code>FileUtil</code> instance. This implementation does nothing.</p>
     */
    private FileUtil() {
    }

    /** Returns an existing regular file within the storage root, resolving symlinks and relative segments. */
    public static File resolveDownloadFile(String directory, String path) throws IOException {
        if (directory == null || directory.isEmpty() || path == null || path.isEmpty()) return null;
        try {
            Path base = Path.of(directory).toFile().getCanonicalFile().toPath();
            Path relative = Path.of(path);
            if (relative.isAbsolute()) return null;
            File file = base.resolve(relative).toFile().getCanonicalFile();
            return file.toPath().startsWith(base) && file.isFile() ? file : null;
        } catch (InvalidPathException invalid) {
            return null;
        }
    }

    public static String adjustFileName(String fileName) {
        return fileName
                .replace(' ', '_')
                .replace('+', '_')          // Not valid in URL
                .replace('%', '_')          // Not valid in URL
                .replace("(", "")           // These characters are used by Windows when a file is downloaded twice
                .replace(")", "");
    }

    public static File createTempFile(String fileName) throws IOException {
        return File.createTempFile(fileName + TEMP_FILE_DELIMITER, ".temp");
    }

    /**
     * <p>Checks if the specified path from the client refers to a file uploaded by {@link #createTempFile(String)}:
     * an existing file directly in the temp directory, named with the delimiter and the ".temp" suffix. The real path
     * is checked, so <code>..</code> and symbolic links can't lead to other files.</p>
     *
     * @param tmpFilePath a path to the uploaded temp file.
     * @param tmpDir the temp directory.
     * @return <code>true</code> if the path refers to an uploaded temp file; <code>false</code> otherwise.
     */
    public static boolean isUploadedTmpFile(String tmpFilePath, String tmpDir) {
        if (tmpFilePath == null || tmpDir == null) {
            return false;
        }
        try {
            java.nio.file.Path file = new File(tmpFilePath).toPath().toRealPath();
            java.nio.file.Path dir = new File(tmpDir).toPath().toRealPath();
            String name = file.getFileName().toString();
            return dir.equals(file.getParent()) && java.nio.file.Files.isRegularFile(file) &&
                    name.contains(TEMP_FILE_DELIMITER) && name.endsWith(".temp");
        } catch (IOException e) {
            // The file doesn't exist
            return false;
        }
    }

    /** Copies the upload, leaving ownership of the input stream with the caller. */
    public static void writeToFile(InputStream uploadedInputStream, String uploadedFileLocation) throws IOException {
        try (FileOutputStream out = new FileOutputStream(new File(uploadedFileLocation))) {
            uploadedInputStream.transferTo(out);
        }
    }

    public static String getNameFromTmpPath(String tmpFilePath) {
        File localFile = new File(tmpFilePath);
        if (!localFile.getName().contains(TEMP_FILE_DELIMITER)) {
            throw new RuntimeException("Temp file should contain the delimiter: " + tmpFilePath);
        }
        return localFile.getName().split(TEMP_FILE_DELIMITER)[0];
    }

    /**
     * <p>Moves the specified uploaded file to desired location related to specified customer account.
     * The target file name is determined from the tmp file name</p>
     *
     * @param customer a customer account which the file belongs to.
     * @param filesDirectory a directory which holds all the files maintained by the application.
     * @param localPath an optional local path to move file to.
     * @param tmpFilePath a path to a temorary file to be moved.
     * @return a file referencing the moved file if operation was successful; <code>null</code> otherwise.
     * @throws FileExistsException if file already exists in
     */
    public static File moveFile(Customer customer, String filesDirectory, String localPath, String tmpFilePath) {
        return moveFile(customer, filesDirectory, localPath, tmpFilePath, null);
    }

    /** Resolves a tenant-relative path, rejecting symbolic links within the tenant's storage directory. */
    public static File resolveCustomerFile(Customer customer, String baseDirectory, String relativePath) {
        if (customer == null || baseDirectory == null || relativePath == null || relativePath.trim().isEmpty()) {
            return null;
        }
        String customerDir = customer.getFilesDir() != null ? customer.getFilesDir() : "";
        try {
            Path root = Path.of(baseDirectory).toAbsolutePath().normalize();
            if (Files.exists(root)) {
                root = root.toRealPath();
            }
            Path customerRoot = customerDir.isEmpty() ? root : root.resolve(customerDir).normalize();
            if (!customerRoot.startsWith(root)) {
                return null;
            }
            if (Files.exists(customerRoot)) {
                customerRoot = customerRoot.toRealPath();
                if (!customerRoot.startsWith(root)) {
                    return null;
                }
            }
            String normalizedRel = relativePath.replace("\\", "/");
            while (normalizedRel.startsWith("/")) {
                normalizedRel = normalizedRel.substring(1);
            }
            if (normalizedRel.isEmpty() || normalizedRel.indexOf('\0') >= 0) {
                return null;
            }
            Path target = customerRoot.resolve(normalizedRel).normalize();
            if (!target.startsWith(customerRoot) || target.equals(customerRoot)) {
                return null;
            }
            // Reject symlinks on the target or any existing ancestor inside customerRoot
            Path check = target;
            while (check != null && !check.equals(customerRoot)) {
                if (Files.isSymbolicLink(check)) {
                    return null;
                }
                if (Files.exists(check)) {
                    Path real = check.toRealPath();
                    if (!real.startsWith(customerRoot)) {
                        return null;
                    }
                }
                check = check.getParent();
            }
            return target.toFile();
        } catch (IOException | InvalidPathException e) {
            return null;
        }
    }

    public static File moveFile(Customer customer, String filesDirectory, String localPath, String tmpFilePath, String newName) {
        File localFile = new File(tmpFilePath);
        String fileName = newName != null ? newName : getNameFromTmpPath(tmpFilePath);
        while (fileName.startsWith("/")) {
            fileName = fileName.substring(1);
        }

        String relPath = (localPath == null || localPath.isEmpty())
                ? fileName
                : localPath + "/" + fileName;
        File file = resolveCustomerFile(customer, filesDirectory, relPath);
        if (file == null) {
            return null;
        }
        // #30610: checked before FileExistsException, on which the callers delete the existing file
        if (isReservedFileName(file.getPath())) {
            throw new SecurityException("Reserved file name: " + file.getName());
        }
        file.getParentFile().mkdirs();

        if (file.exists()) {
            throw new FileExistsException(customer, file.getName());
        }

        final boolean success = localFile.renameTo(file);
        if (success) {
            return file;
        } else {
            // Try to copy and delete because rename can fail due to different file systems
            // For example, on Tomcat 9 renaming from /tmp to /var/lib/tomcat9/work will fail due to sandbox restrictions
            try (FileInputStream inputStream = new FileInputStream(localFile)) {
                writeToFile(inputStream, file.getAbsolutePath());
                localFile.delete();
                return file;
            } catch (Exception e) {
                e.printStackTrace();
                return null;
            }
        }

    }

    public static String translateURLToLocalFilePath(Customer customer, String url, String baseUrl) {
        final String prefixWithoutCustomer = baseUrl + "/files/";
        String prefix = prefixWithoutCustomer;
        if (customer.getFilesDir() != null && !customer.getFilesDir().isEmpty()) {
            prefix += customer.getFilesDir() + "/";
        }
        if (url.startsWith(prefix)) {
            final String path = url.substring(prefix.length());
            // #30611: the URL is set by a user and must not lead outside of the customer's directory
            if (hasParentSegment(path)) {
                return null;
            }
            return path.replace("/", File.separator);
        }

        return null;
    }

    /**
     * <p>Deletes the specified file on local file system.</p>
     *
     * @param baseDirectory a path to a base directory where all application files are stored..
     * @param path a path to a file to delete.
     * @return <code>true</code> if file was deleted successfully; <code>false</code> otherwise.
     */
    public static boolean deleteFile(Customer customer, String baseDirectory, String path) {
        final File fileToDelete = resolveCustomerFile(customer, baseDirectory, path);
        if (fileToDelete == null || !fileToDelete.isFile()) {
            return false;
        }
        return fileToDelete.delete();
    }

    public static String createFileUrl(String baseUrl, String customerDir, String fileName) {
        // TODO: Use files.directory from XML config!
        String url = baseUrl + "/files/";
        if (customerDir != null && !customerDir.equals("")) {
            url += customerDir + "/";
        }
        url += fileName;
        return url;
    }

    public static String downloadTextFile(URL url) throws IOException {
        try (InputStream input = openHttpUrl(url, true, 1024 * 1024, null)) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    public static void downloadFile(URL url, String directory, String name) throws IOException {
        URLConnection conn = url.openConnection();
        conn.setConnectTimeout(10_000);
        conn.setReadTimeout(30_000);
        try (InputStream input = conn.getInputStream()) {
            File file = new File(directory, name);
            if (file.exists()) {
                file.delete();
            }
            try (OutputStream output = new FileOutputStream(file)) {
                input.transferTo(output);
            }
        }
    }

    private static final long MAX_HTTP_DOWNLOAD_BYTES = 512L * 1024L * 1024L;

    public static void validateHttpTarget(URL url, boolean blockSiteLocal) throws IOException {
        String protocol = url.getProtocol();
        if (!"http".equalsIgnoreCase(protocol) && !"https".equalsIgnoreCase(protocol)) {
            throw new IOException("Unsupported URL protocol: " + protocol);
        }
        String host = url.getHost();
        if (host == null || host.isBlank()) {
            throw new IOException("Missing URL host");
        }
        for (java.net.InetAddress addr : java.net.InetAddress.getAllByName(host)) {
            if (addr.isAnyLocalAddress()
                    || addr.isLoopbackAddress()
                    || addr.isLinkLocalAddress()
                    || addr.isMulticastAddress()
                    || (blockSiteLocal && addr.isSiteLocalAddress())) {
                throw new IOException("Refusing restricted HTTP target: " + host);
            }
        }
    }

    /**
     * <p>Opens a stream to an URL supplied by a user: only http and https are allowed (no file:, jar:, ftp: etc.),
     * blocking loopback/link-local/multicast addresses on every redirect hop, with timeouts and a response size cap.</p>
     *
     * @param externalUrl an URL to open.
     * @return a bounded stream with the URL content (to be closed by the caller).
     * @throws IOException if the URL is invalid, uses another protocol or can't be read.
     */
    public static InputStream openHttpUrl(String externalUrl) throws IOException {
        return openHttpUrl(new URL(externalUrl), false, MAX_HTTP_DOWNLOAD_BYTES, null);
    }

    public static InputStream openUpdateUrl(URL url, String authorization) throws IOException {
        return openHttpUrl(url, true, MAX_HTTP_DOWNLOAD_BYTES, authorization);
    }

    private static InputStream openHttpUrl(URL initial, boolean blockSiteLocal, long limit, String authorization)
            throws IOException {
        URL currentUrl = initial;
        final int maxRedirects = 5;
        for (int redirects = 0; redirects <= maxRedirects; redirects++) {
            validateHttpTarget(currentUrl, blockSiteLocal);
            java.net.HttpURLConnection conn = (java.net.HttpURLConnection) currentUrl.openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(30000);
            if (authorization != null && sameOrigin(initial, currentUrl)) {
                conn.setRequestProperty("Authorization", authorization);
            }
            int status = conn.getResponseCode();
            if (status == java.net.HttpURLConnection.HTTP_MOVED_PERM
                    || status == java.net.HttpURLConnection.HTTP_MOVED_TEMP
                    || status == java.net.HttpURLConnection.HTTP_SEE_OTHER
                    || status == 307 || status == 308) {
                String location = conn.getHeaderField("Location");
                conn.disconnect();
                if (location == null || location.isBlank() || redirects == maxRedirects) {
                    throw new IOException("HTTP redirect failed (status=" + status + ")");
                }
                currentUrl = new URL(currentUrl, location);
                continue;
            }
            if (status != java.net.HttpURLConnection.HTTP_OK) {
                conn.disconnect();
                throw new IOException("HTTP request failed with status " + status);
            }
            if (conn.getContentLengthLong() > limit) {
                conn.disconnect();
                throw new IOException("HTTP response exceeds maximum allowed size");
            }
            try {
                return new BoundedHttpInputStream(conn.getInputStream(), conn, limit);
            } catch (IOException | RuntimeException e) {
                conn.disconnect();
                throw e;
            }
        }
        throw new IOException("Too many HTTP redirects");
    }

    private static int effectivePort(URL url) {
        return url.getPort() != -1 ? url.getPort() : url.getDefaultPort();
    }

    private static boolean sameOrigin(URL a, URL b) {
        return a.getProtocol().equalsIgnoreCase(b.getProtocol())
                && a.getHost().equalsIgnoreCase(b.getHost())
                && effectivePort(a) == effectivePort(b);
    }

    static final class BoundedHttpInputStream extends FilterInputStream {
        private final java.net.HttpURLConnection conn;
        private final long maxBytes;
        private final long expectedBytes;
        private long readBytes;

        BoundedHttpInputStream(InputStream in, java.net.HttpURLConnection conn, long maxBytes) {
            super(in);
            this.conn = conn;
            this.maxBytes = maxBytes;
            this.expectedBytes = conn.getContentLengthLong();
        }

        @Override
        public int read() throws IOException {
            int b = super.read();
            checkLength(b == -1 ? -1 : 1);
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = super.read(b, off, len);
            checkLength(n);
            return n;
        }

        private void checkLength(int count) throws IOException {
            if (count < 0) {
                if (expectedBytes >= 0 && readBytes != expectedBytes) {
                    throw new IOException("Incomplete HTTP response");
                }
            } else if ((readBytes += count) > maxBytes) {
                throw new IOException("HTTP response exceeds maximum allowed size");
            }
        }

        @Override
        public void close() throws IOException {
            try {
                super.close();
            } finally {
                conn.disconnect();
            }
        }
    }

    /**
     * <p>Checks if the path contains a ".." segment. Unlike {@link #isSafePath(String)}, file names like
     * <code>app..apk</code> are allowed.</p>
     *
     * @param path a path to check.
     * @return <code>true</code> if the path contains a ".." segment; <code>false</code> otherwise.
     */
    public static boolean hasParentSegment(String path) {
        return Arrays.asList(path.split("[/\\\\]")).contains("..");
    }

    /**
     * <p>Checks if the file name is reserved for the web panel update (#30610): the update scripts install the WAR
     * named in the manifest, so users must not create or replace the manifest and WAR files.</p>
     *
     * @param path a file name or a path to check.
     * @return <code>true</code> if a user may not create a file with this name; <code>false</code> otherwise.
     */
    public static boolean isReservedFileName(String path) {
        if (path == null) {
            return false;
        }
        // File drops the trailing slashes, so "name.war/" is recognized too
        final String name = new File(path).getName().toLowerCase(Locale.ROOT);
        return name.equals(WEB_MANIFEST_FILE_NAME) || name.endsWith(".war");
    }

    public static boolean isSafePath(String path) {
        return path == null || !path.contains("..");
    }
}
