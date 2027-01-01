package com.hmdm.plugins.devicelog.rest.resource;

import com.hmdm.persistence.UnsecureDAO;
import com.hmdm.persistence.domain.Device;
import com.hmdm.plugin.service.PluginStatusCache;
import com.hmdm.plugins.devicelog.persistence.DeviceLogDAO;
import com.hmdm.plugins.devicelog.model.DeviceLogRecord;
import com.hmdm.plugins.devicelog.rest.json.AppliedDeviceLogRule;
import com.hmdm.plugins.devicelog.rest.json.DeviceLogFilter;
import com.hmdm.rest.json.Response.ResponseStatus;
import com.hmdm.plugins.devicelog.rest.json.UploadedDeviceLogRecord;
import com.hmdm.util.BackgroundTaskRunnerService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

class DeviceLogUploadTest {
    @Test
    void legacyProviderCannotAcknowledgeAnUploadItCannotStoreSafely() {
        var logs = new DeviceLogDAO() {
            public List<DeviceLogRecord> findAll(DeviceLogFilter filter) { return List.of(); }
            public long countAll(DeviceLogFilter filter) { return 0; }
            public List<AppliedDeviceLogRule> getDeviceLogRules(String number) { return List.of(); }
            public int insertDeviceLogRecords(String number, String ip, List<UploadedDeviceLogRecord> batch) {
                throw new AssertionError("Cannot safely resolve a reassigned number");
            }
        };
        var devices = mock(UnsecureDAO.class);
        var tasks = mock(BackgroundTaskRunnerService.class);
        var resource = new DeviceLogPublicResource(logs, mock(PluginStatusCache.class), devices, tasks);
        var device = new Device();
        device.setId(5);
        device.setCustomerId(7);
        when(devices.getDeviceByNumber("phone")).thenReturn(device);
        assertEquals(ResponseStatus.ERROR, resource.uploadLogs("phone", List.of(new UploadedDeviceLogRecord()),
                mock(HttpServletRequest.class)).getStatus());
        verifyNoInteractions(tasks);
    }

    @Test
    void queuedUploadKeepsOriginalIdentityAfterNumberReassignment() {
        var logs = mock(DeviceLogDAO.class);
        when(logs.supportsIdentityBoundUploads()).thenReturn(true);
        var devices = mock(UnsecureDAO.class);
        var tasks = mock(BackgroundTaskRunnerService.class);
        var resource = new DeviceLogPublicResource(logs, mock(PluginStatusCache.class), devices, tasks);
        var device = new Device();
        device.setId(5);
        device.setCustomerId(7);
        when(devices.getDeviceByNumber("phone")).thenReturn(device);
        var batch = List.of(new UploadedDeviceLogRecord());
        resource.uploadLogs("phone", batch, mock(HttpServletRequest.class));
        var job = ArgumentCaptor.forClass(Runnable.class);
        verify(tasks).submitTask(job.capture());
        device.setId(9);
        device.setCustomerId(11);
        job.getValue().run();
        verify(logs).insertDeviceLogRecords("phone", 5, 7, null, batch);
        verify(devices, times(1)).getDeviceByNumber("phone");
    }
}
