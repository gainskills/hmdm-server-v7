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

package com.hmdm.rest.resource;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import jakarta.inject.Named;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import com.hmdm.persistence.ApplicationDAO;
import com.hmdm.rest.filter.PublicIPFilter;
import com.hmdm.util.CryptoUtil;
import com.hmdm.util.FileUtil;
import org.apache.poi.util.IOUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Singleton
public class DownloadFilesServlet extends HttpServlet {
    private final ApplicationDAO applicationDAO;
    private final String filesDirectory;
    private final File baseDirectory;
    private final PublicIPFilter publicIPFilter;

    private boolean secureEnrollment;
    private String hashSecret;

    private static final String HEADER_ENROLLMENT_SIGNATURE = "X-Request-Signature";
    private static final String CONTENT_TYPE_APK = "application/vnd.android.package-archive";

    private static final Logger log = LoggerFactory.getLogger(DownloadFilesServlet.class);

    @Inject
    public DownloadFilesServlet(ApplicationDAO applicationDAO,
                                PublicIPFilter publicIPFilter,
                                @Named("files.directory") String filesDirectory,
                                @Named("secure.enrollment") boolean secureEnrollment,
                                @Named("hash.secret") String hashSecret) {
        this.applicationDAO = applicationDAO;
        this.filesDirectory = filesDirectory;
        this.baseDirectory = new File(filesDirectory);
        this.publicIPFilter = publicIPFilter;
        this.secureEnrollment = secureEnrollment;
        this.hashSecret = hashSecret;
        if (!this.baseDirectory.exists()) {
            this.baseDirectory.mkdirs();
        }

    }

    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        String path = req.getRequestURI();
        if (path == null) {
            resp.sendError(404);
            return;
        }
        try {
            // URLDecoder applies form rules. A plus is literal in a URI path.
            path = URLDecoder.decode(path.replace("+", "%2B"), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException malformed) {
            resp.sendError(400);
            return;
        }
        int filesIdx = path.indexOf("/files/", 0);
        if (filesIdx < 0 || path.indexOf(0) >= 0) {
            resp.sendError(404);
            return;
        }
        path = path.substring(filesIdx + "/files/".length());

        if (!publicIPFilter.match(req)) {
            log.warn("Request blocked by IP: " + req.getRemoteAddr());
            resp.sendError(403);
            return;
        }

        // Legacy private installations generated /files//name for an empty customer directory.
        // Match main-app URLs on the normalized relative path, while verifying signatures against the original path.
        String relativePath = path.startsWith("/") ? path.substring(1) : path;
        String escapedLikePath = relativePath.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        if (secureEnrollment && !applicationDAO.isMainApp("%/" + escapedLikePath)) {
            String signature = req.getHeader(HEADER_ENROLLMENT_SIGNATURE);
            if (signature == null) {
                log.warn("No signature for file request " + req.getRequestURL().toString());
                resp.sendError(403);
                return;
            }
            if (!CryptoUtil.checkRequestSignature(signature, hashSecret + path)) {
                log.warn("Wrong signature for file request {}", path);
                resp.sendError(403);
                return;
            }
        }

        File file = FileUtil.resolveDownloadFile(this.filesDirectory, relativePath);
        if (file != null) {

            // Validators and range support, required by CDNs (e.g. Google Cloud CDN) to cache large files.
            // HTTP dates have a one-second precision, so milliseconds are dropped
            long lastModified = file.lastModified() / 1000 * 1000;
            // ETag must be stable across requests, restarts and cluster nodes (a CDN compares it between range
            // requests), so it's derived from size and modification time, like nginx does
            String etag = "\"" + Long.toHexString(file.length()) + "-" + Long.toHexString(lastModified) + "\"";
            resp.setHeader("Accept-Ranges", "bytes");
            resp.setDateHeader("Last-Modified", lastModified);
            resp.setHeader("ETag", etag);

            if (isNotModified(req, etag, lastModified)) {
                // Client can use cached files
                resp.setStatus(304);
                return;
            }

            // Cross XSS vulnerability fix: prevent opening a potentially malicious file having the Headwind MDM domain
            // (set before the Range check so partial responses carry it too)
            String safeFileName = file.getName().replace("\"", "_").replace("\r", "").replace("\n", "");
            resp.setHeader("X-Content-Type-Options", "nosniff");
            resp.addHeader("Content-Disposition", "attachment; filename=\"" + safeFileName + "\"");

            String range = req.getHeader("Range");
            if (range != null && range.startsWith("bytes=") && isIfRangeMatching(req, etag, lastModified)
                    && sendPartialContent(range.substring(6), file, resp)) {
                return;
            }

            try (InputStream input = new FileInputStream(file)) {
                ServletOutputStream outputStream = resp.getOutputStream();
                long length = file.length();
                if (length <= 2147483647L) {
                    resp.setContentLength((int)length);
                } else {
                    resp.addHeader("Content-Length", Long.toString(length));
                }
                if (file.getAbsolutePath().endsWith(".apk")) {
                    resp.setContentType(CONTENT_TYPE_APK);
                }

                IOUtils.copy(input, outputStream);
                outputStream.flush();
            }
        } else {
            resp.sendError(404);
        }

    }

    /**
     * Checks If-None-Match (weak comparison) or, if it is absent, If-Modified-Since.
     */
    private boolean isNotModified(HttpServletRequest req, String etag, long lastModified) {
        String ifNoneMatch = req.getHeader("If-None-Match");
        if (ifNoneMatch != null) {
            for (String tag : ifNoneMatch.split(",")) {
                tag = tag.trim();
                if (tag.startsWith("W/")) {
                    tag = tag.substring(2);
                }
                if (tag.equals("*") || tag.equals(etag)) {
                    return true;
                }
            }
            return false;
        }
        long modifiedSince = getDateHeader(req, "If-Modified-Since");
        return modifiedSince != -1 && modifiedSince >= lastModified;
    }

    /**
     * Checks If-Range: a range is served only if the client's copy is still current (strong comparison).
     * Otherwise the whole file is sent.
     */
    private boolean isIfRangeMatching(HttpServletRequest req, String etag, long lastModified) {
        String ifRange = req.getHeader("If-Range");
        if (ifRange == null) {
            return true;
        }
        ifRange = ifRange.trim();
        if (ifRange.startsWith("\"") || ifRange.startsWith("W/")) {
            return ifRange.equals(etag);
        }
        return getDateHeader(req, "If-Range") == lastModified;
    }

    private long getDateHeader(HttpServletRequest req, String name) {
        try {
            return req.getDateHeader(name);
        } catch (IllegalArgumentException e) {
            return -1;
        }
    }

    /**
     * Sends a single byte range ("first-last", "first-" or "-suffixLength"; positions are inclusive).
     *
     * @return false if the range can't be parsed or lists several ranges: the caller then sends the
     * whole file, which HTTP allows. True if a response has been sent (206, or 416 for a range
     * outside the file).
     */
    private boolean sendPartialContent(String rangeStr, File file, HttpServletResponse resp) {
        long length = file.length();
        long start;
        long end;
        try {
            if (rangeStr.contains(",")) {
                return false;
            }
            int dash = rangeStr.indexOf('-');
            if (dash < 0) {
                return false;
            }
            String first = rangeStr.substring(0, dash).trim();
            String last = rangeStr.substring(dash + 1).trim();
            if (first.isEmpty()) {
                // Suffix range: the last N bytes of the file
                long suffixLength = Long.parseLong(last);
                if (suffixLength <= 0) {
                    return sendRangeNotSatisfiable(length, resp);
                }
                start = Math.max(0, length - suffixLength);
                end = length - 1;
            } else {
                start = Long.parseLong(first);
                long lastPos = last.isEmpty() ? Long.MAX_VALUE : Long.parseLong(last);
                if (start < 0 || lastPos < start) {
                    // Not a valid range ("5-4"): ignored, like an unparsable one
                    return false;
                }
                end = Math.min(lastPos, length - 1);
            }
        } catch (NumberFormatException e) {
            return false;
        }

        if (start >= length) {
            return sendRangeNotSatisfiable(length, resp);
        }

        long contentLength = end - start + 1;
        resp.setStatus(206);
        resp.setHeader("Content-Range", "bytes " + start + "-" + end + "/" + length);
        resp.setContentLengthLong(contentLength);
        if (file.getAbsolutePath().endsWith(".apk")) {
            resp.setContentType(CONTENT_TYPE_APK);
        }

        try (RandomAccessFile input = new RandomAccessFile(file, "r")) {
            input.seek(start);
            ServletOutputStream outputStream = resp.getOutputStream();
            byte[] buffer = new byte[65536];
            long remaining = contentLength;
            while (remaining > 0) {
                int read = input.read(buffer, 0, (int) Math.min(buffer.length, remaining));
                if (read < 0) {
                    break;
                }
                outputStream.write(buffer, 0, read);
                remaining -= read;
            }
            outputStream.flush();
        } catch (Exception e) {
            e.printStackTrace();
        }
        return true;
    }

    private boolean sendRangeNotSatisfiable(long length, HttpServletResponse resp) {
        resp.setStatus(416);
        resp.setHeader("Content-Range", "bytes */" + length);
        resp.setContentLength(0);
        return true;
    }
}
