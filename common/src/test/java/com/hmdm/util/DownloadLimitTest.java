package com.hmdm.util;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DownloadLimitTest {
    @Test
    void limitsUnknownLengthAndRejectsPrematureEnd() throws Exception {
        var connection = mock(HttpURLConnection.class);
        when(connection.getContentLengthLong()).thenReturn(-1L, 5L, 4L);
        for (int limit : new int[]{3, 5}) {
            try (var input = new FileUtil.BoundedHttpInputStream(new ByteArrayInputStream(new byte[4]), connection, limit)) {
                assertThrows(IOException.class, () -> input.transferTo(OutputStream.nullOutputStream()));
            }
        }
        try (var input = new FileUtil.BoundedHttpInputStream(new ByteArrayInputStream(new byte[4]), connection, 4)) {
            assertEquals(4, input.readAllBytes().length);
        }
        verify(connection, times(3)).disconnect();
    }
}
