package com.hmdm.rest.resource;

import com.hmdm.persistence.CommonDAO;
import com.hmdm.persistence.ConfigurationDAO;
import com.hmdm.persistence.DeviceDAO;
import com.hmdm.persistence.UserRoleSettingsDAO;
import com.hmdm.persistence.domain.Application;
import com.hmdm.persistence.domain.ApplicationType;
import com.hmdm.persistence.domain.Configuration;
import com.hmdm.persistence.domain.Device;
import com.hmdm.persistence.domain.DeviceSearchRequest;
import com.hmdm.persistence.domain.Settings;
import com.hmdm.persistence.domain.User;
import com.hmdm.persistence.domain.UserRole;
import com.hmdm.persistence.domain.UserRoleSettings;
import com.hmdm.rest.json.LookupItem;
import com.hmdm.security.SecurityContext;
import jakarta.ws.rs.core.StreamingOutput;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DeviceExportTest {

    @AfterEach
    void tearDown() {
        SecurityContext.release();
    }

    @Test
    void exportDevicesMatchesVisibleUiColumnsAndValues() throws Exception {
        UserRole role = new UserRole();
        role.setId(2);
        User user = new User();
        user.setId(1);
        user.setCustomerId(1);
        user.setUserRole(role);
        SecurityContext.init(user);

        UserRoleSettings roleSettings = new UserRoleSettings();
        roleSettings.setColumnDisplayedDeviceStatus(true);
        roleSettings.setColumnDisplayedDeviceDate(false);
        roleSettings.setColumnDisplayedDeviceNumber(true);
        roleSettings.setColumnDisplayedDeviceImei(true);
        roleSettings.setColumnDisplayedDeviceModel(true);
        roleSettings.setColumnDisplayedDevicePermissionsStatus(true);
        roleSettings.setColumnDisplayedDeviceAppInstallStatus(true);
        roleSettings.setColumnDisplayedDeviceFilesStatus(true);
        roleSettings.setColumnDisplayedDeviceConfiguration(true);
        roleSettings.setColumnDisplayedDeviceGroup(true);
        roleSettings.setColumnDisplayedLauncherVersion(true);
        roleSettings.setColumnDisplayedBatteryLevel(true);
        roleSettings.setColumnDisplayedMdmMode(true);
        roleSettings.setColumnDisplayedCustom1(true);
        roleSettings.setColumnDisplayedCustom2(true);

        Settings customerSettings = new Settings();
        customerSettings.setCustomPropertyName1("Asset Tag");
        customerSettings.setCustomPropertyName2(""); // blank custom name is hidden in UI too

        Configuration cfg = new Configuration();
        cfg.setId(10);
        cfg.setName("Kiosk Config");
        var pinned = new Application();
        pinned.setType(ApplicationType.app);
        pinned.setPkg("com.hmdm.launcher");
        pinned.setVersion("6.15");
        pinned.setUrl("pinned.apk");
        pinned.setSelected(true);
        var latest = new Application();
        latest.setType(ApplicationType.app);
        latest.setPkg(pinned.getPkg());
        latest.setVersion("7.0");
        latest.setUrl("latest.apk");
        cfg.setApplications(List.of(pinned, latest));

        Device device = new Device();
        device.setId(100);
        device.setNumber("DEV-01");
        device.setStatusCode("green");
        device.setImei("server-imei");
        device.setConfigurationId(10);
        device.setLauncherPkg("com.hmdm.launcher");
        device.setGroups(List.of(new LookupItem(1, "Store A"), new LookupItem(2, "East")));
        device.setCustom1("TAG-99");
        device.setCustom2("IGNORED");
        device.setInfo("""
                {
                  "imei": "device-imei",
                  "model": "Pixel 8",
                  "permissions": [1, 1, 1],
                  "batteryLevel": 87,
                  "mdmMode": true,
                  "applications": [{"pkg": "com.hmdm.launcher", "version": "6.15"}],
                  "files": []
                }
                """);

        DeviceDAO deviceDAO = mock(DeviceDAO.class);
        doAnswer(call -> {
            call.getArgument(1, DeviceDAO.ExportWriter.class).write(List.of(device));
            return null;
        }).when(deviceDAO).exportDevices(any(), any());
        ConfigurationDAO configDAO = mock(ConfigurationDAO.class);
        when(configDAO.getDevicePageConfigurations(any())).thenReturn(Map.of(10, cfg));
        var configFileDAO = mock(com.hmdm.persistence.ConfigurationFileDAO.class);
        when(configFileDAO.getDevicePageFiles(any())).thenReturn(Map.of(10, List.of()));
        CommonDAO commonDAO = mock(CommonDAO.class);
        when(commonDAO.getSettings()).thenReturn(customerSettings);
        UserRoleSettingsDAO roleSettingsDAO = mock(UserRoleSettingsDAO.class);
        when(roleSettingsDAO.getUserRoleSettings(2)).thenReturn(roleSettings);

        DeviceResource resource = new DeviceResource(
                deviceDAO, configDAO, null, configFileDAO, commonDAO, null, roleSettingsDAO);

        var response = resource.exportDevices(new DeviceSearchRequest());
        assertEquals(200, response.getStatus());

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ((StreamingOutput) response.getEntity()).write(out);
        String[] lines = out.toString(StandardCharsets.UTF_8).split("\n");

        assertEquals(2, lines.length);
        assertEquals(
                "Status,Device number,IMEI,Model,Permissions,Installation,Files,Configuration,Group,Launcher version,Battery level,MDM mode,Asset Tag",
                lines[0]);
        assertEquals(
                "green,DEV-01,device-imei,Pixel 8,OK,OK,OK,Kiosk Config,Store A; East,6.15,87%,Yes,TAG-99",
                lines[1]);
    }
}
