package com.hmdm.persistence;

import com.google.inject.Injector;
import com.hmdm.event.EventService;
import com.hmdm.persistence.domain.DeviceListSortBy;
import com.hmdm.persistence.domain.DeviceSearchRequest;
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
    @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "HMDM_TEST_PG_URL", matches = "jdbc:postgresql:.*")
    void groupSortPagesEachDeviceOnceByFirstVisibleGroup() throws Exception {
        var config = new org.apache.ibatis.session.Configuration();
        config.getTypeAliasRegistry().registerAliases("com.hmdm.persistence.domain");
        config.addMapper(DeviceMapper.class);
        try (var db = java.sql.DriverManager.getConnection(System.getenv("HMDM_TEST_PG_URL"));
             var session = new org.apache.ibatis.session.SqlSessionFactoryBuilder().build(config).openSession(db);
             var sql = db.createStatement()) {
            db.setAutoCommit(false);
            sql.execute("""
                    CREATE SCHEMA group_sort_test;
                    SET LOCAL search_path = group_sort_test;
                    CREATE FUNCTION mdm_resolve_device_property(text,text) RETURNS text LANGUAGE sql AS 'SELECT $1';
                    CREATE FUNCTION mdm_device_permissions_index(text) RETURNS int LANGUAGE sql AS 'SELECT 0';
                    CREATE FUNCTION mdm_device_launcher_version(text,text) RETURNS text LANGUAGE sql AS 'SELECT $1';
                    CREATE TEMP TABLE devices(id int, customerId int, number text, configurationId int, lastUpdate bigint,
                        enrollTime bigint, description text, info text, infojson jsonb, imei text, phone text, publicIp text,
                        custom1 text, custom2 text, custom3 text, oldNumber text, fastSearch text);
                    CREATE TEMP TABLE configurations(id int, name text, mainAppId int);
                    CREATE TEMP TABLE applicationVersions(id int, applicationId int, version text);
                    CREATE TEMP TABLE applications(id int, pkg text);
                    CREATE TEMP TABLE configurationApplicationParameters(configurationId int, applicationId int, skipVersionCheck boolean);
                    CREATE TEMP TABLE users(id int, allDevicesAvailable boolean);
                    CREATE TEMP TABLE deviceStatuses(deviceId int, applicationsStatus text, configFilesStatus text);
                    CREATE TEMP TABLE groups(id int, customerId int, name text);
                    CREATE TEMP TABLE deviceGroups(deviceId int, groupId int);
                    CREATE TEMP TABLE userDeviceGroupsAccess(id int, userId int, groupId int);
                    INSERT INTO users VALUES (7,true),(8,false);
                    INSERT INTO groups VALUES (1,1,'Alpha'),(2,1,'Beta'),(3,1,'Zulu');
                    INSERT INTO userDeviceGroupsAccess VALUES (1,8,2),(2,8,3);
                    INSERT INTO devices(id,customerId,number) VALUES (1,1,'one'),(2,1,'two');
                    INSERT INTO deviceGroups VALUES (1,1),(1,3),(2,2);
                    """);
            var mapper = session.getMapper(DeviceMapper.class);
            var request = new DeviceSearchRequest();
            request.setCustomerId(1);
            request.setPageSize(1);
            request.setSortBy(DeviceListSortBy.GROUP);
            for (int user : List.of(7, 8)) {
                request.setUserId(user);
                for (String direction : List.of("asc", "desc")) {
                    request.setSortDir(direction);
                    assertEquals(2L, mapper.countAllDevices(request));
                    var expected = (user == 7) == direction.equals("asc") ? List.of(1, 2) : List.of(2, 1);
                    for (int page = 1; page <= 2; page++) {
                        request.setPageNum(page);
                        assertEquals(expected.get(page - 1), mapper.getAllDevices(request).getFirst().getId());
                    }
                    request.setPageNum(3);
                    assertTrue(mapper.getAllDevices(request).isEmpty(), "Duplicate device on page 3");
                    try (var cursor = mapper.exportDevices(request)) {
                        var ids = new java.util.ArrayList<Integer>();
                        for (var device : cursor) {
                            ids.add(device.getId());
                            if (device.getId() == 1) assertEquals(2, device.getGroups().size());
                        }
                        assertEquals(expected, ids);
                    }
                }
            }
        }
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "HMDM_TEST_PG_URL", matches = "jdbc:postgresql:.*")
    void dashboardCountsEachVisibleReportOnceAtBothThresholds() throws Exception {
        initUser();
        var config = new org.apache.ibatis.session.Configuration();
        config.getTypeAliasRegistry().registerAliases("com.hmdm.persistence.domain");
        config.addMapper(DeviceMapper.class);
        try (var db = java.sql.DriverManager.getConnection(System.getenv("HMDM_TEST_PG_URL"));
             var session = new org.apache.ibatis.session.SqlSessionFactoryBuilder().build(config).openSession(db);
             var sql = db.createStatement()) {
            db.setAutoCommit(false);
            sql.execute("""
                    CREATE TEMP TABLE devices(id int, customerId int, configurationId int, lastUpdate bigint, enrollTime bigint);
                    CREATE TEMP TABLE configurations(id int PRIMARY KEY, customerId int, name text);
                    CREATE TEMP TABLE users(id int, customerId int, allDevicesAvailable boolean);
                    CREATE TEMP TABLE deviceStatuses(deviceId int PRIMARY KEY, applicationsStatus text);
                    CREATE TEMP TABLE groups(id int, customerId int);
                    CREATE TEMP TABLE deviceGroups(deviceId int, groupId int);
                    CREATE TEMP TABLE userDeviceGroupsAccess(id int, userId int, groupId int);
                    INSERT INTO users VALUES (7,1,false);
                    INSERT INTO groups VALUES (1,1),(2,1);
                    INSERT INTO userDeviceGroupsAccess VALUES (1,7,1),(2,7,2);
                    INSERT INTO configurations VALUES (10,1,'Fleet'),(20,2,'Other');
                    INSERT INTO deviceGroups VALUES (1,1),(1,2),(2,1),(3,1),(4,1),(5,1),(6,1);
                    INSERT INTO devices SELECT id,1,10,floor(extract(epoch from now())*1000)::bigint - age,
                        floor(extract(epoch from now())*1000)::bigint FROM (VALUES
                        (1,2699999),(2,2700000),(3,7199999),(4,7200000)) t(id,age);
                    INSERT INTO devices VALUES (5,1,10,0,NULL),(6,2,20,1,1),(7,1,10,1,1);
                    INSERT INTO deviceStatuses VALUES (1,'SUCCESS'),(2,'FAILURE'),(3,'VERSION_MISMATCH');
                    """);
            var dao = newDeviceDAO(session.getMapper(DeviceMapper.class));
            var dashboard = dao.getDashboard();
            var status = dashboard.statusSummary();
            assertEquals(List.of("green", "yellow", "red"), status.stream().map(ChartItem::getStringAttr).toList());
            assertEquals(List.of(1, 2, 1), status.stream().map(ChartItem::getNumber).toList());
            assertEquals(5, dashboard.counts().total());
            assertEquals(4, dashboard.counts().enrolled());
            assertEquals(List.of(1, 1, 1), dashboard.installSummary().stream().map(ChartItem::getNumber).toList());
            assertEquals(List.of(new DeviceMapper.DashboardCounts("Fleet", 1, 2, 1, 1, 1, 1, 4, 0, 0)),
                    dashboard.configurations());
            assertEquals(4, dashboard.monthly().getLast().getNumber());
            assertEquals(4, dashboard.monthly().stream().mapToInt(ChartItem::getNumber).sum());
            assertEquals(1L, session.getMapper(DeviceMapper.class).countOnlineDevices());
        }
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
        ArgumentCaptor<Long[]> captor = ArgumentCaptor.forClass(Long[].class);
        when(mapper.monthlyEnrollments(eq(7), eq(1), captor.capture())).thenReturn(Collections.nCopies(12, 0));

        DeviceDAO dao = newDeviceDAO(mapper);
        List<ChartItem> monthly = dao.getDevicesEnrolledMonthly();

        assertEquals(12, monthly.size());
        verify(mapper).monthlyEnrollments(eq(7), eq(1), any());
        assertEquals(13, captor.getValue().length);
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(captor.getValue()[0]);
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
