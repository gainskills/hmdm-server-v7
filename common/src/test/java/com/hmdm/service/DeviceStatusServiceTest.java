package com.hmdm.service;

import com.google.inject.Guice;
import com.hmdm.event.EventService;
import com.hmdm.persistence.ApplicationDAO;
import com.hmdm.persistence.ConfigurationUpdatedEventListener;
import com.hmdm.persistence.domain.Application;
import com.hmdm.persistence.domain.User;
import com.hmdm.persistence.mapper.ApplicationMapper;
import com.hmdm.rest.json.ApplicationConfigurationLink;
import com.hmdm.rest.json.ApplicationVersionConfigurationLink;
import com.hmdm.rest.json.LinkConfigurationsToAppRequest;
import com.hmdm.rest.json.LinkConfigurationsToAppVersionRequest;
import com.hmdm.security.SecurityContext;
import com.hmdm.util.BackgroundTaskRunnerService;
import com.hmdm.persistence.domain.ApplicationType;
import com.hmdm.persistence.domain.ConfigurationFile;
import com.hmdm.persistence.domain.Device;
import com.hmdm.persistence.domain.DeviceSummaryRequest;
import com.hmdm.persistence.mapper.ConfigurationFileMapper;
import com.hmdm.persistence.mapper.ConfigurationMapper;
import com.hmdm.persistence.mapper.DeviceMapper;
import com.hmdm.rest.json.DeviceConfigurationFile;
import com.hmdm.rest.json.DeviceInfo;
import java.sql.DriverManager;
import java.util.List;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.Test;

import static com.hmdm.service.DeviceStatusService.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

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
    void launcherSkipFlagAppliesToExportInputsWithoutSqlSuppression() {
        var device = new Device();
        device.setLauncherPkg("launcher");
        device.setLauncherVersion("7.0");
        device.setSkipLauncherVersionCheck(true);
        var info = new DeviceInfo();
        info.setApplications(List.of(app("launcher", "6.0")));
        var required = app("launcher", "7.0");
        required.setSkipVersion(true);
        assertEquals(DeviceApplicationsStatus.SUCCESS, evaluateDeviceApplicationsStatus(List.of(required), info, device));
        device.setSkipLauncherVersionCheck(false);
        assertEquals(DeviceApplicationsStatus.VERSION_MISMATCH, evaluateDeviceApplicationsStatus(List.of(required), info, device));
        assertEquals(DeviceApplicationsStatus.FAILURE, evaluateDeviceApplicationsStatus(List.of(required, app("missing", "1")), info, device));
    }

    @Test
    void firstReportedVersionWinsAndMissingAppsTakePriority() {
        var device = new Device();
        var info = new DeviceInfo();
        info.setApplications(List.of(app("a", "1"), app("a", "2")));
        var required = app("a", "2");
        assertEquals(DeviceApplicationsStatus.VERSION_MISMATCH, evaluateDeviceApplicationsStatus(List.of(required), info, device));
        assertEquals(DeviceApplicationsStatus.FAILURE, evaluateDeviceApplicationsStatus(List.of(required, app("b", "1")), info, device));
        required.setVersion("0");
        assertEquals(DeviceApplicationsStatus.SUCCESS, evaluateDeviceApplicationsStatus(List.of(required), info, device));
        required.setAction(2);
        required.setVersion("1");
        assertEquals(DeviceApplicationsStatus.VERSION_MISMATCH, evaluateDeviceApplicationsStatus(List.of(required), info, device));
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "HMDM_TEST_PG_URL", matches = "jdbc:postgresql:.*")
    void dashboardTracksLauncherReassignmentAndRemovalWithoutDeviceSync() throws Exception {
        var config = new Configuration();
        config.getTypeAliasRegistry().registerAliases("com.hmdm.persistence.domain");
        config.addMapper(DeviceMapper.class);
        config.addMapper(ApplicationMapper.class);
        try (var db = DriverManager.getConnection(System.getenv("HMDM_TEST_PG_URL"));
             var session = new SqlSessionFactoryBuilder().build(config).openSession(db);
             var statement = db.createStatement()) {
            statement.execute("""
                    CREATE TEMP TABLE devices(id int, customerId int, configurationId int, info text, enrollTime bigint);
                    CREATE TEMP TABLE configurations(id int, customerId int, mainAppId int, name text, contentAppId int, kioskMode boolean);
                    CREATE TEMP TABLE rechecks(dummy int);
                    CREATE FUNCTION pg_temp.count_rechecks() RETURNS trigger LANGUAGE plpgsql AS $$
                    BEGIN INSERT INTO rechecks VALUES (1); RETURN NULL; END $$;
                    CREATE TRIGGER count_rechecks AFTER UPDATE ON configurations
                        FOR EACH STATEMENT EXECUTE FUNCTION pg_temp.count_rechecks();
                    CREATE TEMP TABLE configurationApplications(id serial, configurationId int, applicationId int,
                        applicationVersionId int, action int, remove boolean, showIcon boolean, screenOrder int,
                        keyCode int, bottom boolean, longTap boolean);
                    CREATE TEMP TABLE applicationVersions(id int, applicationId int, version text, versionCode int,
                        url text, split boolean, urlArmeabi text, urlArm64 text, apkHash text);
                    CREATE TEMP TABLE applications(id int, customerId int, pkg text, latestVersion int,
                        name text, system boolean, type text, showIcon boolean, useKiosk boolean);
                    CREATE TEMP TABLE customers(id int, master boolean, name text);
                    CREATE TEMP TABLE configurationApplicationParameters(configurationId int, applicationId int, skipVersionCheck boolean);
                    CREATE TEMP TABLE deviceStatuses(deviceId int CONSTRAINT deviceStatuses_pr_key PRIMARY KEY,
                                                     configFilesStatus text, applicationsStatus text);
                    CREATE TEMP TABLE users(id int, allDevicesAvailable boolean, allConfigAvailable boolean);
                    CREATE TEMP TABLE userConfigurationAccess(id int, userId int, configurationId int);
                    CREATE TEMP TABLE groups(id int, customerId int);
                    CREATE TEMP TABLE deviceGroups(deviceId int, groupId int);
                    CREATE TEMP TABLE userDeviceGroupsAccess(id int, userId int, groupId int);
                    INSERT INTO users VALUES (4,true,true);
                    INSERT INTO customers VALUES (1,true),(2,false);
                    INSERT INTO applications VALUES (10,1,'launcher',20);
                    INSERT INTO applicationVersions VALUES (19,10,'0.1.0'),(20,10,'0.9.0');
                    INSERT INTO configurations VALUES (30,2,19,NULL,19,true),(31,2,19,NULL,19,true);
                    INSERT INTO devices VALUES (7,2,30,'{"applications":[{"pkg":"launcher","version":"0.1.0"}]}',1),
                                               (8,2,30,'{"applications":[{"pkg":"launcher","version":"0.9.0"}]}',1),
                                               (9,2,31,'{"applications":[{"pkg":"launcher","version":"0.1.0"}]}',1);
                    """);
            var mapper = session.getMapper(DeviceMapper.class);
            var apps = mock(ConfigurationMapper.class);
            var service = new DeviceStatusService(mapper, apps, mock(ConfigurationFileMapper.class));
            var scan = new ConfigurationBatch();
            service.recalcDeviceStatuses(7, scan);
            service.recalcDeviceStatuses(8, scan);
            verify(apps).getPlainConfigurationAppsOptimized(30);
            service.recalcDeviceStatuses(9);
            var filter = new DeviceSummaryRequest(4, 2, null, DeviceApplicationsStatus.VERSION_MISMATCH,
                    1L, null, null, null, null);
            assertEquals(true, mapper.hasVisiblePendingDevices(4, 2, new Integer[]{30}, new Integer[0]));
            assertEquals(false, mapper.hasVisiblePendingDevices(4, 1, new Integer[0], new Integer[]{7}));
            statement.execute("INSERT INTO users VALUES (5,false,false)");
            assertEquals(false, mapper.hasVisiblePendingDevices(5, 2, new Integer[]{30}, new Integer[]{7}));
            statement.execute("INSERT INTO groups VALUES (6,2); INSERT INTO deviceGroups VALUES (7,6); "
                    + "INSERT INTO userDeviceGroupsAccess VALUES (1,5,6)");
            assertEquals(true, mapper.hasVisiblePendingDevices(5, 2, new Integer[0], new Integer[]{7}));
            assertEquals(List.of(30, 31), session.getMapper(ApplicationMapper.class)
                    .findConfigurationIdsUsingApplication(10).stream().sorted().toList());
            assertEquals(0L, mapper.countAllDevicesForSummary(filter));

            // Execute the real listener inline so the assertions do not race the worker queue.
            var runner = mock(BackgroundTaskRunnerService.class);
            doAnswer(call -> {
                call.<Runnable>getArgument(0).run();
                return null;
            }).when(runner).submitTask(any(Runnable.class));
            var events = new EventService(runner);
            events.addEventListener(new ConfigurationUpdatedEventListener(mapper, service));
            var dao = new ApplicationDAO(session.getMapper(ApplicationMapper.class), null, "", "", "", null, events);
            var user = new User();
            user.setId(4);
            user.setCustomerId(2);
            user.setAllConfigAvailable(true);
            var link = new ApplicationVersionConfigurationLink();
            link.setConfigurationId(30);
            link.setAction(1);
            var request = new LinkConfigurationsToAppVersionRequest();
            request.setApplicationVersionId(20);
            var second = new ApplicationVersionConfigurationLink();
            second.setConfigurationId(31);
            second.setAction(1);
            request.setConfigurations(List.of(link, second));
            SecurityContext.init(user);
            try {
                dao.updateApplicationVersionConfigurations(request, user);
                try (var rows = statement.executeQuery("SELECT count(*) FROM rechecks")) {
                    rows.next();
                    assertEquals(2, rows.getInt(1), "one main and one content recheck for both configurations");
                }
                service.recalcDeviceStatuses(7, scan);
                // One lookup per configuration per batch, including the invalidated scan.
                verify(apps, org.mockito.Mockito.times(3)).getPlainConfigurationAppsOptimized(30);
                assertEquals(2L, mapper.countAllDevicesForSummary(filter));
                try (var row = statement.executeQuery("SELECT applicationsStatus FROM deviceStatuses WHERE deviceId = 7")) {
                    row.next();
                    assertEquals("VERSION_MISMATCH", row.getString(1));
                }
                dao.updateApplicationVersionConfigurations(request, user);
                verify(runner).submitTask(any(Runnable.class)); // one batch, no task on unchanged save

                var unchanged = new LinkConfigurationsToAppRequest();
                unchanged.setApplicationId(10);
                unchanged.setConfigurations(session.getMapper(ApplicationMapper.class).getApplicationConfigurations(2, 4, 10));
                dao.updateApplicationConfigurations(unchanged);
                verify(runner).submitTask(any(Runnable.class));

                request.setConfigurations(List.of(second));
                dao.updateApplicationVersionConfigurations(request, user);
                assertEquals(1L, mapper.countAllDevicesForSummary(filter));

                try (var rows = statement.executeQuery("SELECT contentAppId, kioskMode FROM configurations ORDER BY id")) {
                    rows.next();
                    assertEquals(null, rows.getObject(1));
                    assertEquals(false, rows.getBoolean(2));
                    rows.next();
                    assertEquals(20, rows.getInt(1));
                    assertEquals(true, rows.getBoolean(2));
                }
                // Remove the remaining assignment through the application-level dialog.
                var removal = new ApplicationConfigurationLink();
                removal.setConfigurationId(31);
                try (var row = statement.executeQuery("SELECT id FROM configurationApplications WHERE configurationId = 31")) {
                    row.next();
                    removal.setId(row.getInt(1));
                }
                var unlink = new LinkConfigurationsToAppRequest();
                unlink.setApplicationId(10);
                unlink.setConfigurations(List.of(removal));
                dao.updateApplicationConfigurations(unlink);
                assertEquals(0L, mapper.countAllDevicesForSummary(filter));
                filter.setAppStatus(DeviceApplicationsStatus.SUCCESS);
                assertEquals(3L, mapper.countAllDevicesForSummary(filter));

                removal.setId(null);
                removal.setAction(1);
                var idle = new ApplicationConfigurationLink();
                idle.setConfigurationId(30);
                unlink.setConfigurations(List.of(idle, removal));
                db.setAutoCommit(false);
                dao.updateApplicationConfigurations(unlink);
                // No link existed to lock and both app pointers are null, so no UPDATE touches this row.
                try (var row = statement.executeQuery("SELECT xmax = pg_current_xact_id()::xid FROM configurations WHERE id = 31")) {
                    row.next();
                    assertEquals(true, row.getBoolean(1), "first assignment must lock the parent configuration");
                }
                db.commit();
                dao.updateApplicationConfigurations(unlink);
                try (var rows = statement.executeQuery("SELECT count(*) FROM configurationApplications WHERE configurationId = 31")) {
                    rows.next();
                    assertEquals(1, rows.getInt(1));
                }
                try (var row = statement.executeQuery("SELECT xmax = pg_current_xact_id()::xid FROM configurations WHERE id = 30")) {
                    row.next();
                    assertEquals(false, row.getBoolean(1), "an unassigned candidate must not be locked");
                }
                db.commit();

                // Replace 31 with 30. Neither has app pointers left, so rechecks cannot mask missing locks.
                statement.execute("""
                        INSERT INTO configurations(id,customerId) VALUES (32,2),(33,2);
                        INSERT INTO configurationApplications(configurationId,applicationId,applicationVersionId,action)
                            VALUES (33,10,20,1);
                        UPDATE users SET allConfigAvailable = false WHERE id = 4;
                        INSERT INTO userConfigurationAccess VALUES (1,4,30),(2,4,31),(3,4,32);
                        """);
                user.setAllConfigAvailable(false);
                db.commit();
                request.setConfigurations(List.of(link));
                dao.updateApplicationVersionConfigurations(request, user);
                try (var rows = statement.executeQuery("""
                        SELECT array_agg(id ORDER BY id) FROM configurations WHERE xmax = pg_current_xact_id()::xid
                        """)) {
                    rows.next();
                    assertEquals("{30,31}", rows.getString(1), "serialize additions and omitted removals");
                }
                try (var row = statement.executeQuery("SELECT xmax = pg_current_xact_id()::xid FROM applicationVersions WHERE id = 20")) {
                    row.next();
                    assertEquals(true, row.getBoolean(1), "disjoint replacements of one version must serialize");
                }
                try (var rows = statement.executeQuery("SELECT array_agg(configurationId ORDER BY configurationId) FROM configurationApplications")) {
                    rows.next();
                    assertEquals("{30,33}", rows.getString(1), "preserve inaccessible assignments");
                }
            } finally {
                SecurityContext.release();
            }
        }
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
