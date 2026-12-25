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
import java.nio.file.InvalidPathException;
import java.nio.file.Path;

/**
 * <p>An utility class for managing the files on local file system.</p>
 *
 * @author isv
 */
public final class FileUtil {
    private static final String TEMP_FILE_DELIMITER = "1111111";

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

    /**
     * <p>Moves the specified uploaded file to desired location related to specified customer account.
     * The target file name is explicitly specified</p>
     *
     * @param customer a customer account which the file belongs to.
     * @param filesDirectory a directory which holds all the files maintained by the application.
     * @param localPath an optional local path to move file to.
     * @param tmpFilePath a path to a temorary file to be moved.
     * @return a file referencing the moved file if operation was successful; <code>null</code> otherwise.
     * @throws FileExistsException if file already exists in
     */
    private static File resolveCustomerFile(Customer customer, String baseDirectory, String relativePath) {
        if (customer == null || baseDirectory == null || relativePath == null || relativePath.trim().isEmpty()) {
            return null;
        }
        String customerDir = customer.getFilesDir() != null ? customer.getFilesDir() : "";
        Path root = Path.of(baseDirectory).toAbsolutePath().normalize();
        Path customerRoot = customerDir.isEmpty() ? root : root.resolve(customerDir).normalize();
        if (!customerRoot.startsWith(root)) {
            return null;
        }
        String normalizedRel = relativePath.replace("\\", "/");
        while (normalizedRel.startsWith("/")) {
            normalizedRel = normalizedRel.substring(1);
        }
        if (normalizedRel.isEmpty()) {
            return null;
        }
        Path target = customerRoot.resolve(normalizedRel).normalize();
        if (!target.startsWith(customerRoot) || target.equals(customerRoot)) {
            return null;
        }
        return target.toFile();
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
        URLConnection conn = url.openConnection();
        conn.setConnectTimeout(10_000);
        conn.setReadTimeout(30_000);
        try (InputStream input = conn.getInputStream()) {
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

    /**
     * <p>Opens a stream to an URL supplied by a user: only http and https are allowed (no file:, jar:, ftp: etc.),
     * with connect and read timeouts.</p>
     *
     * @param externalUrl an URL to open.
     * @return a stream with the URL content (to be closed by the caller).
     * @throws IOException if the URL is invalid, uses another protocol or can't be read.
     */
    public static InputStream openHttpUrl(String externalUrl) throws IOException {
        URL url = new URL(externalUrl);
        String protocol = url.getProtocol();
        if (!"http".equalsIgnoreCase(protocol) && !"https".equalsIgnoreCase(protocol)) {
            throw new IOException("Unsupported URL protocol: " + protocol);
        }
        URLConnection connection = url.openConnection();
        connection.setConnectTimeout(10000);
        connection.setReadTimeout(30000);
        return connection.getInputStream();
    }

    public static boolean isSafePath(String path) {
        return path == null || !path.contains("..");
    }
}
