package com.hmdm.service;

import com.hmdm.persistence.domain.Application;
import com.hmdm.persistence.domain.ApplicationType;
import com.hmdm.persistence.domain.ConfigurationFile;
import com.hmdm.rest.json.DeviceConfigurationFile;
import com.hmdm.rest.json.DeviceInfo;
import java.util.List;
import org.junit.jupiter.api.Test;

import static com.hmdm.service.DeviceStatusService.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

class DeviceStatusServiceTest {
    private Application app(String pkg, String version) {
        var app = new Application();
        app.setType(ApplicationType.app);
        app.setUrl("test.apk");
        app.setPkg(pkg);
        app.setVersion(version);
        app.setAction(1);
        return app;
    }

    @Test
    void firstReportedVersionWinsAndMissingAppsTakePriority() {
        var info = new DeviceInfo();
        info.setApplications(List.of(app("a", "1"), app("a", "2")));
        var required = app("a", "2");
        assertEquals(DeviceApplicationsStatus.VERSION_MISMATCH, evaluateDeviceApplicationsStatus(List.of(required), info));
        assertEquals(DeviceApplicationsStatus.FAILURE, evaluateDeviceApplicationsStatus(List.of(required, app("b", "1")), info));
        required.setVersion("0");
        assertEquals(DeviceApplicationsStatus.SUCCESS, evaluateDeviceApplicationsStatus(List.of(required), info));
        required.setAction(2);
        required.setVersion("1");
        assertEquals(DeviceApplicationsStatus.VERSION_MISMATCH, evaluateDeviceApplicationsStatus(List.of(required), info));
    }

    @Test
    void fileTimestampToleranceAndRemovalSemanticsStayIntact() {
        var info = new DeviceInfo();
        var required = new ConfigurationFile();
        required.setDevicePath("a");
        required.setLastUpdate(1L);
        var file = new DeviceConfigurationFile();
        file.setPath("a");
        file.setLastUpdate(3_600_001L);
        info.setFiles(List.of(file));
        assertEquals(DeviceConfigFilesStatus.UP_TO_DATE, evaluateDeviceConfigurationFilesStatus(List.of(required), info));
        file.setLastUpdate(3_600_002L);
        assertEquals(DeviceConfigFilesStatus.OTHER, evaluateDeviceConfigurationFilesStatus(List.of(required), info));
        info.setFiles(List.of());
        assertEquals(DeviceConfigFilesStatus.MISSING, evaluateDeviceConfigurationFilesStatus(List.of(required), info));
        required.setRemove(true);
        assertEquals(DeviceConfigFilesStatus.OTHER, evaluateDeviceConfigurationFilesStatus(List.of(required), info));
    }
}
