package com.hmdm.plugins.audit.rest.filter;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import java.io.*;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

public class ServletRequestAuditWrapper extends HttpServletRequestWrapper {
    static final int MAX_CAPTURE_BYTES = 256 * 1024;

    private final ByteArrayOutputStream captured = new ByteArrayOutputStream(1024);
    private boolean truncated;
    private ServletInputStream wrappedStream;

    public ServletRequestAuditWrapper(HttpServletRequest request) throws IOException {
        super(request);
    }

    @Override
    public ServletInputStream getInputStream() throws IOException {
        if (wrappedStream != null) {
            return wrappedStream;
        }
        final ServletInputStream delegate = super.getInputStream();
        wrappedStream = new ServletInputStream() {
            @Override
            public boolean isFinished() {
                return delegate.isFinished();
            }

            @Override
            public boolean isReady() {
                return delegate.isReady();
            }

            @Override
            public void setReadListener(ReadListener readListener) {
                delegate.setReadListener(readListener);
            }

            @Override
            public int read() throws IOException {
                int b = delegate.read();
                if (b != -1) {
                    captureByte(b);
                }
                return b;
            }

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                int count = delegate.read(b, off, len);
                if (count > 0) {
                    captureBytes(b, off, count);
                }
                return count;
            }
        };
        return wrappedStream;
    }

    @Override
    public BufferedReader getReader() throws IOException {
        return new BufferedReader(new InputStreamReader(this.getInputStream(), resolveCharset()));
    }

    private void captureByte(int b) {
        if (captured.size() < MAX_CAPTURE_BYTES) {
            captured.write(b);
        } else {
            truncated = true;
        }
    }

    private void captureBytes(byte[] b, int off, int len) {
        int remaining = MAX_CAPTURE_BYTES - captured.size();
        if (remaining > 0) {
            int toCopy = Math.min(len, remaining);
            captured.write(b, off, toCopy);
            if (len > remaining) {
                truncated = true;
            }
        } else {
            truncated = true;
        }
    }

    private Charset resolveCharset() {
        String encoding = getCharacterEncoding();
        if (encoding != null && !encoding.isBlank()) {
            try {
                return Charset.forName(encoding);
            } catch (IllegalArgumentException ignored) {
                // Fall back to UTF-8
            }
        }
        return StandardCharsets.UTF_8;
    }

    public boolean isBodyTruncated() {
        return truncated;
    }

    public String getBody() {
        return captured.toString(resolveCharset());
    }
}
