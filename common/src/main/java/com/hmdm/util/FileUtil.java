/*
 *
 * Headwind MDM: Open Source Android MDM Software
 * https://h-mdm.com
 *
 * Copyright (C) 2019 Headwind Solutions LLC (http://h-sms.com)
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

    public static void writeToFile(InputStream uploadedInputStream, String uploadedFileLocation) {
        try (FileOutputStream out = new FileOutputStream(new File(uploadedFileLocation))) {
            byte[] bytes = new byte[1024];

            int read;
            while((read = uploadedInputStream.read(bytes)) != -1) {
                out.write(bytes, 0, read);
            }

            out.flush();

        } catch (IOException e) {
            e.printStackTrace();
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
    public static File moveFile(Customer customer, String filesDirectory, String localPath, String tmpFilePath, String newName) {
        File localFile = new File(tmpFilePath);
        String fileName = newName != null ? newName : getNameFromTmpPath(tmpFilePath);
        while (fileName.startsWith("/")) {
            fileName = fileName.substring(1);
        }

        String filePath;
        if (localPath == null || localPath.isEmpty()) {
            filePath = String.format("%s/%s/%s", filesDirectory, customer.getFilesDir(), fileName);
        } else {
            filePath = String.format("%s/%s/%s/%s", filesDirectory, customer.getFilesDir(), localPath, fileName);
        }
        File file = new File(filePath.replace("/", File.separator));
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
            try {
                FileInputStream inputStream = new FileInputStream(localFile);
                writeToFile(inputStream, file.getAbsolutePath());
                inputStream.close();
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
        String filePath = String.format("%s/%s", baseDirectory, customer.getFilesDir()).replace("/", File.separator);
        final File fileToDelete = new File(filePath, path);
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
        BufferedInputStream bis = new BufferedInputStream(url.openStream());
        StringBuffer stringBuffer = new StringBuffer();
        byte[] buffer = new byte[1024];
        int count=0;
        while((count = bis.read(buffer,0,1024)) != -1) {
            stringBuffer.append(new String(buffer, StandardCharsets.UTF_8));
        }
        bis.close();
        return stringBuffer.toString();
    }

    public static void downloadFile(URL url, String directory, String name) throws IOException {
        BufferedInputStream bis = new BufferedInputStream(url.openStream());
        File file = new File(directory, name);
        if (file.exists()) {
            file.delete();
        }
        FileOutputStream fos = new FileOutputStream(file);
        byte[] buffer = new byte[1024];
        int count=0;
        while((count = bis.read(buffer,0,1024)) != -1) {
            fos.write(buffer, 0, count);
        }
        bis.close();
        fos.close();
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
