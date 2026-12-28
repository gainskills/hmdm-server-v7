package com.hmdm.plugins.devicelog.rest.resource;

import com.hmdm.persistence.UnsecureDAO;
import com.hmdm.persistence.domain.Device;
import com.hmdm.plugin.service.PluginStatusCache;
import com.hmdm.plugins.devicelog.persistence.DeviceLogDAO;
import com.hmdm.plugins.devicelog.rest.json.UploadedDeviceLogRecord;
import com.hmdm.util.BackgroundTaskRunnerService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.mockito.Mockito.*;

class DeviceLogUploadTest {
    @Test
    void queuedUploadKeepsOriginalIdentityAfterNumberReassignment() {
        var logs = mock(DeviceLogDAO.class);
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
        verify(logs).insertDeviceLogRecords(5, 7, null, batch);
        verify(devices, times(1)).getDeviceByNumber("phone");
    }
}
