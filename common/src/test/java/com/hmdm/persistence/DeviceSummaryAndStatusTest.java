package com.hmdm.persistence;

import com.google.inject.Injector;
import com.hmdm.event.EventService;
import com.hmdm.persistence.domain.DeviceSummaryRequest;
import com.hmdm.persistence.domain.SummaryConfigItem;
import com.hmdm.persistence.domain.User;
import com.hmdm.persistence.mapper.ConfigurationMapper;
import com.hmdm.persistence.mapper.DeviceMapper;
import com.hmdm.rest.json.ChartItem;
import com.hmdm.security.SecurityContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class DeviceSummaryAndStatusTest {

    @AfterEach
    void tearDown() {
        SecurityContext.release();
    }

    private DeviceDAO newDeviceDAO(DeviceMapper mapper) {
        Injector injector = mock(Injector.class);
        when(injector.getAllBindings()).thenReturn(Collections.emptyMap());
        return new DeviceDAO(
                mapper,
                mock(ConfigurationMapper.class),
                mock(ApplicationSettingDAO.class),
                injector,
                mock(EventService.class),
                5
        );
    }

    private void initUser() {
        User u = new User();
        u.setId(7);
        u.setCustomerId(1);
        SecurityContext.init(u);
    }

    @Test
    void onlineSummaryUsesFourHourThresholdForRedOfflineBucket() {
        initUser();
        DeviceMapper mapper = mock(DeviceMapper.class);
        long[] capturedMaxOnline = new long[3];
        int[] idx = {0};
        when(mapper.countAllDevicesForSummary(any(DeviceSummaryRequest.class))).thenAnswer(inv -> {
            DeviceSummaryRequest req = inv.getArgument(0);
            capturedMaxOnline[idx[0]++] = req.getMaxOnlineTime() != null ? req.getMaxOnlineTime() : -1L;
            return 1L;
        });

        DeviceDAO dao = newDeviceDAO(mapper);
        List<ChartItem> summary = dao.getStatusSummary();

        assertEquals(3, summary.size());
        assertEquals("red", summary.get(2).getStringAttr());
        // Yellow maxOnlineTime is ~1h ago; Red maxOnlineTime must be ~4h ago (3 hours earlier than yellow's max)
        long diffMs = capturedMaxOnline[1] - capturedMaxOnline[2];
        assertEquals(3L * 3600L * 1000L, diffMs);
    }

    @Test
    void summaryByConfigPassesTopConfigIdsWithoutMutatingCallerItems() {
        initUser();
        DeviceMapper mapper = mock(DeviceMapper.class);
        SummaryConfigItem returned = new SummaryConfigItem();
        returned.setId(10);
        returned.setName("Prod");
        returned.setCounter(5);
        when(mapper.countDevicesByConfig(any(DeviceSummaryRequest.class))).thenReturn(List.of(returned));

        SummaryConfigItem top1 = new SummaryConfigItem();
        top1.setId(10);
        top1.setName("Prod");
        top1.setCounter(12);
        SummaryConfigItem top2 = new SummaryConfigItem();
        top2.setId(20);
        top2.setName("Staging");
        top2.setCounter(8);

        DeviceDAO dao = newDeviceDAO(mapper);
        List<SummaryConfigItem> result = dao.getSummaryByConfig(new DeviceSummaryRequest(), List.of(top1, top2));

        ArgumentCaptor<DeviceSummaryRequest> captor = ArgumentCaptor.forClass(DeviceSummaryRequest.class);
        verify(mapper).countDevicesByConfig(captor.capture());
        assertEquals(List.of(10, 20), captor.getValue().getConfigIds());

        assertEquals(2, result.size());
        assertEquals(5, result.get(0).getCounter());
        assertEquals(0, result.get(1).getCounter());
        // Caller's topConfigs items must not be mutated in place
        assertEquals(8, top2.getCounter());
    }

    @Test
    void devicesEnrolledMonthlyAlignsToFirstDayOfMonthAtMidnight() {
        initUser();
        DeviceMapper mapper = mock(DeviceMapper.class);
        ArgumentCaptor<DeviceSummaryRequest> captor = ArgumentCaptor.forClass(DeviceSummaryRequest.class);
        when(mapper.countAllDevicesForSummary(captor.capture())).thenReturn(0L);

        DeviceDAO dao = newDeviceDAO(mapper);
        List<ChartItem> monthly = dao.getDevicesEnrolledMonthly();

        assertEquals(12, monthly.size());
        DeviceSummaryRequest first = captor.getAllValues().get(0);
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(first.getMinEnrollTime());
        assertEquals(1, cal.get(Calendar.DAY_OF_MONTH));
        assertEquals(0, cal.get(Calendar.HOUR_OF_DAY));
        assertEquals(0, cal.get(Calendar.MINUTE));
        assertEquals(0, cal.get(Calendar.SECOND));
        assertEquals(0, cal.get(Calendar.MILLISECOND));
    }

    @Test
    void enrollmentWindowsIncludeOnlyTheirLowerBoundary() {
        var config = new org.apache.ibatis.session.Configuration();
        config.getTypeAliasRegistry().registerAliases("com.hmdm.persistence.domain");
        config.addMapper(DeviceMapper.class);
        var request = new DeviceSummaryRequest();
        request.setMinEnrollTime(100L);
        request.setMaxEnrollTime(200L);
        for (String method : List.of("countAllDevicesForSummary", "countDevicesByConfig")) {
            String sql = config.getMappedStatement(DeviceMapper.class.getName() + "." + method)
                    .getBoundSql(request).getSql();
            assertTrue(sql.contains("devices.enrollTime >= ?"), sql);
            assertTrue(sql.contains("devices.enrollTime < ?"), sql);
        }
    }

    @Test
    void mappersAvoidTempTableCartesianExplosionAndInvalidInClause() throws Exception {
        Path base = Path.of("").toAbsolutePath();
        if (!Files.isDirectory(base.resolve("src/main/java/com/hmdm/persistence/mapper"))) {
            base = base.resolve("common");
        }
        Path mapperDir = base.resolve("src/main/java/com/hmdm/persistence/mapper");

        String configXml = Files.readString(mapperDir.resolve("ConfigurationMapper.xml"));
        assertFalse(configXml.contains("CREATE TEMP TABLE"), "getConfigurationApplications should use CTE instead of CREATE TEMP TABLE");
        assertTrue(configXml.contains("applicationVersions.urlArmeabi, applicationVersions.urlArm64"));

        String userXml = Files.readString(mapperDir.resolve("UserMapper.xml"));
        assertTrue(userXml.contains("select=\"findUserGroups\""));
        assertTrue(userXml.contains("select=\"findUserConfigurations\""));

        String deviceXml = Files.readString(mapperDir.resolve("DeviceMapper.xml"));
        assertFalse(deviceXml.contains("IN (#{configIds})"));
        assertTrue(deviceXml.contains("collection=\"configIds\""));
    }
}
