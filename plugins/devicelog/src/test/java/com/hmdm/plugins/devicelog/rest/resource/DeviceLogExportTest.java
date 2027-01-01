package com.hmdm.plugins.devicelog.rest.resource;

import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.hmdm.persistence.domain.User;
import com.hmdm.persistence.domain.UserRole;
import com.hmdm.persistence.domain.UserRolePermission;
import com.hmdm.plugins.devicelog.model.DeviceLogRecord;
import com.hmdm.plugins.devicelog.persistence.DeviceLogDAO;
import com.hmdm.plugins.devicelog.rest.json.DeviceLogFilter;
import com.hmdm.security.SecurityContext;
import jakarta.ws.rs.core.StreamingOutput;
import java.io.IOException;
import java.io.OutputStream;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class DeviceLogExportTest {
    private final DeviceLogDAO dao = mock(DeviceLogDAO.class);
    private final DeviceLogFilter filter = new DeviceLogFilter();
    private final DeviceLogResource resource = new DeviceLogResource(dao, null, null);

    @Test
    void diagnosticsOmitDeviceLogContent() {
        var record = new com.hmdm.plugins.devicelog.persistence.postgres.dao.domain.PostgresDeviceLogRecord();
        record.setMessage("private-content");
        var upload = new com.hmdm.plugins.devicelog.rest.json.UploadedDeviceLogRecord();
        upload.setMessage("private-content");
        filter.setMessageFilter("private-content");
        filter.setDeviceFilter("private-content");
        filter.setApplicationFilter("private-content");
        assertFalse(record.toString().contains("private-content"));
        assertFalse(upload.toString().contains("private-content"));
        assertFalse(filter.toString().contains("private-content"));
    }

    @BeforeEach
    void setUp() throws IOException {
        UserRolePermission permission = new UserRolePermission();
        permission.setName("plugin_devicelog_access");
        UserRole role = new UserRole();
        role.setPermissions(List.of(permission));
        User user = new User();
        user.setUserRole(role);
        SecurityContext.init(user);

        DeviceLogRecord record = mock(DeviceLogRecord.class);
        when(record.getCreateTime()).thenReturn(1L);
        doAnswer(call -> {
            DeviceLogDAO.RecordWriter writer = call.getArgument(1);
            writer.write(record);
            writer.write(record);
            return null;
        }).when(dao).export(eq(filter), any());
    }

    @AfterEach
    void releaseContext() {
        SecurityContext.release();
    }

    @Test
    void flushesAfterStreamingTheCursor() throws Exception {
        OutputStream output = mock(OutputStream.class);
        try (var response = resource.exportLogs(filter)) {
            ((StreamingOutput) response.getEntity()).write(output);
        }
        verify(output, times(2)).write(any(byte[].class));
        verify(output).flush();
        verify(dao).export(eq(filter), any());
    }

    @Test
    void stopsWritingAndFetchingWhenClientDisconnects() throws Exception {
        OutputStream output = mock(OutputStream.class);
        doThrow(new IOException("client disconnected")).when(output).write(any(byte[].class));
        try (var response = resource.exportLogs(filter)) {
            org.junit.jupiter.api.Assertions.assertThrows(IOException.class,
                    () -> ((StreamingOutput) response.getEntity()).write(output));
        }
        verify(output).write(any(byte[].class));
        verify(output, never()).flush();
        verify(dao).export(eq(filter), any());
    }

    @Test
    void escapesCsvCommasQuotesNewlinesAndFormulaPrefixes() {
        org.junit.jupiter.api.Assertions.assertEquals("", com.hmdm.util.CsvUtil.escapeCell(null));
        org.junit.jupiter.api.Assertions.assertEquals("plain", com.hmdm.util.CsvUtil.escapeCell("plain"));
        org.junit.jupiter.api.Assertions.assertEquals("\"a,b\"", com.hmdm.util.CsvUtil.escapeCell("a,b"));
        org.junit.jupiter.api.Assertions.assertEquals("\"a\"\"b\"", com.hmdm.util.CsvUtil.escapeCell("a\"b"));
        org.junit.jupiter.api.Assertions.assertEquals("'=CMD('calc')", com.hmdm.util.CsvUtil.escapeCell("=CMD('calc')"));
        org.junit.jupiter.api.Assertions.assertEquals("\"'=1+1,2\"", com.hmdm.util.CsvUtil.escapeCell("=1+1,2"));
    }
}
