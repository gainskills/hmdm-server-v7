package com.hmdm.plugins.deviceinfo.rest;

import com.hmdm.persistence.DeviceDAO;
import com.hmdm.persistence.domain.Device;
import com.hmdm.persistence.domain.User;
import com.hmdm.persistence.domain.UserRole;
import com.hmdm.persistence.domain.UserRolePermission;
import com.hmdm.plugins.deviceinfo.persistence.mapper.DeviceInfoMapper;
import com.hmdm.plugins.deviceinfo.rest.json.DeviceDynamicInfoRecord;
import com.hmdm.plugins.deviceinfo.rest.json.DynamicInfoExportFilter;
import com.hmdm.plugins.deviceinfo.service.DeviceInfoExportService;
import com.hmdm.security.SecurityContext;
import jakarta.ws.rs.core.StreamingOutput;
import org.apache.ibatis.cursor.Cursor;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class DeviceInfoExportTest {
    @Test
    @SuppressWarnings("unchecked")
    void reportsOutputFailureAndClosesCursor() throws IOException {
        var permission = new UserRolePermission();
        permission.setName("plugin_deviceinfo_access");
        var role = new UserRole();
        role.setPermissions(List.of(permission));
        var user = new User();
        user.setUserRole(role);

        var filter = new DynamicInfoExportFilter();
        filter.setDeviceNumber("device-1");
        filter.setFields(new String[0]);
        var devices = mock(DeviceDAO.class);
        var device = new Device();
        device.setId(1);
        when(devices.getDeviceByNumber("device-1")).thenReturn(device);
        var mapper = mock(DeviceInfoMapper.class);
        Cursor<DeviceDynamicInfoRecord> cursor = mock(Cursor.class);
        var rowsRead = new AtomicInteger();
        int totalRows = 2_000;
        var record = new DeviceDynamicInfoRecord();
        record.setLatestUpdateTime(1L);
        when(cursor.iterator()).thenReturn(java.util.stream.IntStream.range(0, totalRows)
                .mapToObj(i -> {
                    rowsRead.incrementAndGet();
                    return record;
                }).iterator());
        when(mapper.searchDynamicDataForExport(filter)).thenReturn(cursor);
        var resource = new DeviceInfoResource(null, null, devices, new DeviceInfoExportService(mapper), null, null);
        var failure = new IOException("client disconnected");
        var output = new OutputStream() {
            @Override
            public void write(int value) throws IOException {
                throw failure;
            }
        };

        SecurityContext.init(user);
        try (var response = resource.exportDevices(filter)) {
            var stream = (StreamingOutput) response.getEntity();
            var exportFailure = assertThrows(jakarta.ws.rs.WebApplicationException.class,
                    () -> stream.write(output));
            org.junit.jupiter.api.Assertions.assertSame(failure, exportFailure.getCause().getCause());
        } finally {
            SecurityContext.release();
        }
        verify(cursor).close();
        assertTrue(rowsRead.get() > 0 && rowsRead.get() < totalRows, "export consumed all rows after disconnect");
    }
}
