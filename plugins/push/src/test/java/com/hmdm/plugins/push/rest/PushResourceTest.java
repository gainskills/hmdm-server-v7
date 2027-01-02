package com.hmdm.plugins.push.rest;

import com.hmdm.notification.PushService;
import com.hmdm.persistence.DeviceDAO;
import com.hmdm.persistence.GroupDAO;
import com.hmdm.persistence.UnsecureDAO;
import com.hmdm.persistence.domain.Device;
import com.hmdm.persistence.mapper.DeviceMapper;
import com.hmdm.plugins.push.persistence.mapper.PushMessageMapper;
import com.hmdm.plugins.push.persistence.mapper.PushScheduleMapper;
import com.hmdm.plugins.push.persistence.domain.PluginPushMessage;
import com.hmdm.plugins.push.rest.json.PushMessageFilter;
import com.hmdm.rest.json.PaginatedData;
import java.sql.DriverManager;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import com.hmdm.persistence.domain.User;
import com.hmdm.persistence.domain.UserRole;
import com.hmdm.persistence.domain.UserRolePermission;
import com.hmdm.plugins.push.guice.module.PushScheduleTaskModule;
import com.hmdm.plugins.push.persistence.PushDAO;
import com.hmdm.plugins.push.persistence.PushScheduleDAO;
import com.hmdm.plugins.push.persistence.domain.PluginPushSchedule;
import com.hmdm.plugins.push.rest.json.PushSendRequest;
import com.hmdm.rest.json.Response.ResponseStatus;
import com.hmdm.security.SecurityContext;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PushResourceTest {
    @Test
    void newManualCleanupRejectsZeroAndReturnsActualCounts() {
        var zero = resource.purgeHistory(0);
        assertEquals(ResponseStatus.ERROR, zero.getStatus());
        verify(messages, never()).purgeOldMessages(anyInt());
        when(messages.purgeHistory(7)).thenReturn(java.util.Map.of("deletedCount", 12, "limitReached", false));
        assertEquals(java.util.Map.of("deletedCount", 12, "limitReached", false), resource.purgeHistory(7).getData());
        when(messages.purgeHistory(7)).thenThrow(new PushDAO.CleanupFailure(500));
        var failed = resource.purgeHistory(7);
        assertEquals(ResponseStatus.ERROR, failed.getStatus());
        assertEquals(java.util.Map.of("deletedCount", 500, "limitReached", false, "partialProgress", true), failed.getData());
        doThrow(com.hmdm.security.SecurityException.onCustomerDataAccessViolation(0, "push")).when(messages).purgeHistory(7);
        assertEquals("error.permission.denied", resource.purgeHistory(7).getMessage());
    }
    @Test
    void pushDiagnosticsOmitContent() {
        var message = new PluginPushMessage();
        message.setPayload("private-content");
        var schedule = new PluginPushSchedule();
        schedule.setPayload("private-content");
        schedule.setComment("private-note");
        var filter = new com.hmdm.plugins.push.rest.json.PushScheduleFilter();
        filter.setPayloadFilter("private-content");
        filter.setMessageFilter("private-content");
        var history = new com.hmdm.plugins.push.rest.json.PushMessageFilter();
        history.setMessageFilter("private-content");
        history.setDeviceFilter("private-content");
        for (var value : java.util.List.of(message, schedule, filter, history)) {
            assertFalse(value.toString().contains("private-"));
        }
    }

    private final PushDAO messages = mock(PushDAO.class);
    private final PushScheduleDAO schedules = mock(PushScheduleDAO.class);
    private final UnsecureDAO system = mock(UnsecureDAO.class);
    private final DeviceDAO devices = mock(DeviceDAO.class);
    private final PushService push = mock(PushService.class);
    private final PushResource resource = new PushResource(messages, schedules, system, devices, push, null, mock(GroupDAO.class));
    private final User user = new User();

    @Test
    @EnabledIfEnvironmentVariable(named = "HMDM_TEST_PG_URL", matches = "jdbc:postgresql:.*")
    void scheduledCommandReachesHistoryWithoutAnAuthenticatedWorker() throws Exception {
        var config = new Configuration();
        config.getTypeAliasRegistry().registerAliases("com.hmdm.persistence.domain");
        config.addMapper(DeviceMapper.class);
        config.addMapper(PushScheduleMapper.class);
        config.addMapper(PushMessageMapper.class);
        try (var db = DriverManager.getConnection(System.getenv("HMDM_TEST_PG_URL"));
             var session = new SqlSessionFactoryBuilder().build(config).openSession(db);
             var statement = db.createStatement()) {
            statement.execute("""
                    CREATE TEMP TABLE users(id int, allDevicesAvailable boolean);
                    CREATE TEMP TABLE devices(id int, customerId int, number text, oldNumber text);
                    CREATE TEMP TABLE deviceGroups(deviceId int, groupId int);
                    CREATE TEMP TABLE groups(id int, customerId int);
                    CREATE TEMP TABLE userDeviceGroupsAccess(userId int, groupId int);
                    CREATE TEMP TABLE plugin_push_schedule(id serial, customerId int, deviceId int, groupId int,
                        configurationId int, scope text, messageType text, payload text, comment text,
                        min text, minBit bit(60), hour text, hourBit bit(24), day text, dayBit bit(31),
                        weekday text, weekdayBit bit(7), month text, monthBit bit(12));
                    CREATE TEMP TABLE plugin_push_messages(id serial, customerId int, deviceId int,
                        ts bigint, messageType text, payload text);
                    INSERT INTO users VALUES (42,true);
                    INSERT INTO devices VALUES (55,10,'own'),(56,20,'foreign');
                    """);
            var targets = new UnsecureDAO(session.getMapper(DeviceMapper.class), null, null, null, null,
                    null, null, null, null, null, null, null, null, null, "", 0, "");
            var history = new PushDAO(session.getMapper(PushMessageMapper.class));
            var tasks = new PushScheduleDAO(session.getMapper(PushScheduleMapper.class));
            var api = new PushResource(history, tasks, targets, devices, push, null, null);
            user.setAllDevicesAvailable(true);
            var task = new PluginPushSchedule();
            task.setScope("all");
            task.setMessageType("clearAppData");
            task.setPayload("""
                    { "pkgs": [ "com.netflix.ninja", "com.google.android.videos", "com.google.android.youtube.tv",
                    "com.google.android.play.games", "com.google.android.youtube.tvmusic", "com.google.android.syncadapters.calendar",
                    "com.google.android.katniss", "com.android.providers.calendar", "com.android.providers.downloads",
                    "com.amazon.amazonvideo.livingroom" ] }""");
            task.setMin("60");
            task.setHour("*");
            task.setDay("*");
            task.setMonth("*");
            task.setWeekday("*");
            assertEquals("plugin.push.invalid.mask", api.saveTask(task).getMessage());
            task.setMin("01");
            task.setHour("14");
            assertEquals(ResponseStatus.OK, api.saveTask(task).getStatus());
            var due = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("Pacific/Auckland"));
            due.set(2026, java.util.Calendar.DECEMBER, 30, 14, 1, 0);
            assertEquals(1, tasks.findMatchingTime(due).size());
            due.add(java.util.Calendar.MINUTE, 1);
            assertTrue(tasks.findMatchingTime(due).isEmpty());

            // Exercise the worker on the current minute regardless of the test host's time zone.
            task.setMin("*");
            task.setHour("*");
            assertEquals(ResponseStatus.OK, api.saveTask(task).getStatus());
            SecurityContext.release();
            new PushScheduleTaskModule(history, targets, tasks, push, null).sendScheduledMessages();
            SecurityContext.init(user);
            var filter = new PushMessageFilter();
            filter.setPageNum(1);
            filter.setPageSize(50);
            filter.setMessageFilter("clearAppData");
            var result = api.getMessages(filter);
            assertEquals(ResponseStatus.OK, result.getStatus());
            var page = (PaginatedData<?>) result.getData();
            assertEquals(1, page.getTotalItemsCount());
            var record = (PluginPushMessage) page.getItems().getFirst();
            assertEquals(55, record.getDeviceId());
            assertEquals(task.getPayload(), record.getPayload());
            verify(push).send(any(), argThat(device -> device.getId() == 55));
        }
    }

    @Test
    void failedTargetLookupDoesNotSkipAnotherCustomersSchedule() {
        var scheduler = new PushScheduleTaskModule(messages, system, schedules, push, null);
        var first = new PluginPushSchedule();
        first.setScope("device");
        first.setDeviceId(7);
        first.setCustomerId(10);
        var second = new PluginPushSchedule();
        second.setScope("all");
        second.setCustomerId(20);
        when(schedules.findMatchingTime(any())).thenReturn(List.of(first, second));
        when(system.getDeviceById(7)).thenThrow(new IllegalStateException("lookup failed"));
        scheduler.sendScheduledMessages();
        verify(system).forEachScheduledPushTarget(eq(20), isNull(), isNull(), any());
    }

    @BeforeEach
    void init() {
        user.setCustomerId(10);
        user.setId(42);
        var role = new UserRole();
        var send = new UserRolePermission();
        send.setName("plugin_push_send");
        var delete = new UserRolePermission();
        delete.setName("plugin_push_delete");
        role.setPermissions(List.of(send, delete));
        user.setUserRole(role);
        SecurityContext.init(user);
    }

    @AfterEach
    void release() {
        SecurityContext.release();
    }

    @Test
    void savingRequiresSendPermissionAndRemovingRequiresDeletePermission() throws Exception {
        user.setAllDevicesAvailable(true);
        var task = new PluginPushSchedule();
        task.setScope("all");
        var permission = new UserRolePermission();
        user.getUserRole().setPermissions(List.of(permission));
        permission.setName("plugin_push_delete");
        assertEquals(ResponseStatus.ERROR, resource.saveTask(task).getStatus());
        verifyNoInteractions(schedules);
        permission.setName("plugin_push_send");
        assertEquals(ResponseStatus.OK, resource.saveTask(task).getStatus());
        verify(schedules).insert(task);
        task.setId(1);
        when(schedules.findById(1)).thenReturn(task);
        assertEquals(ResponseStatus.OK, resource.saveTask(task).getStatus());
        verify(schedules).update(task);
        assertEquals(ResponseStatus.ERROR, resource.removeTask(1).getStatus());
        verify(schedules, never()).delete(1);
        permission.setName("plugin_push_delete");
        assertEquals(ResponseStatus.ERROR, resource.saveTask(task).getStatus());
        verify(schedules).update(task);
        assertEquals(ResponseStatus.OK, resource.removeTask(1).getStatus());
        verify(schedules).delete(1);
    }

    @Test
    void persistenceFailureDoesNotReportSuccess() {
        var target = new Device();
        target.setId(45);
        when(devices.getDeviceByNumber("target")).thenReturn(target);
        var request = new PushSendRequest();
        request.setScope("device");
        request.setDeviceNumber("target");
        org.mockito.Mockito.doThrow(new IllegalStateException("write failed")).when(messages).insertMessage(any());
        assertEquals(ResponseStatus.ERROR, resource.sendMessage(request).getStatus());
        verifyNoInteractions(push);
    }

    @Test
    void invalidTargetsNeverFallBackToAllDevices() {
        var scheduler = new PushScheduleTaskModule(messages, system, schedules, push, null);
        for (String scope : List.of("group", "configuration", "unknown")) {
            for (int id : List.of(-1, 0)) {
                var request = new PushSendRequest();
                request.setScope(scope);
                request.setConfigurationId(id);
                request.setGroupId(id);
                assertEquals(ResponseStatus.ERROR, resource.sendMessage(request).getStatus());
                var task = new PluginPushSchedule();
                task.setCustomerId(10);
                task.setScope(scope);
                task.setGroupId(id);
                task.setConfigurationId(id);
                scheduler.sendScheduledMessage(task);
            }
        }
        verifyNoInteractions(devices, system, push, messages);
    }

    @Test
    void eachBulkScopeSelectsOnlyItsOwnTarget() {
        var scheduler = new PushScheduleTaskModule(messages, system, schedules, push, null);
        for (String scope : List.of("group", "configuration", "all")) {
            var request = new PushSendRequest();
            request.setScope(scope);
            request.setConfigurationId(7);
            request.setGroupId(8);
            assertEquals(ResponseStatus.OK, resource.sendMessage(request).getStatus());
            var task = new PluginPushSchedule();
            task.setCustomerId(10);
            task.setScope(scope);
            task.setConfigurationId(7);
            task.setGroupId(8);
            scheduler.sendScheduledMessage(task);
        }
        verify(devices).forEachPushTarget(eq(8), isNull(), any());
        verify(devices).forEachPushTarget(isNull(), eq(7), any());
        verify(devices).forEachPushTarget(isNull(), isNull(), any());
        verify(system).forEachScheduledPushTarget(eq(10), eq(8), isNull(), any());
        verify(system).forEachScheduledPushTarget(eq(10), isNull(), eq(7), any());
        verify(system).forEachScheduledPushTarget(eq(10), isNull(), isNull(), any());
    }

    @Test
    void onlyFullAccessCanRepairOrDeleteAnOrphanSchedule() throws Exception {
        for (String scope : List.of("device", "group")) {
            var existing = new PluginPushSchedule();
            existing.setCustomerId(10);
            existing.setScope(scope);
            existing.setDeviceId(17);
            existing.setGroupId(18);
            when(schedules.findById(1)).thenReturn(existing);
            var replacement = new PluginPushSchedule();
            replacement.setId(1);
            replacement.setScope("device");
            replacement.setDeviceNumber("valid");
            var device = new Device();
            device.setId(5);
            when(devices.getDeviceByNumber("valid")).thenReturn(device);
            user.setAllDevicesAvailable(false);
            assertEquals(ResponseStatus.ERROR, resource.removeTask(1).getStatus());
            assertEquals(ResponseStatus.ERROR, resource.saveTask(replacement).getStatus());
            user.setAllDevicesAvailable(true);
            assertEquals(ResponseStatus.OK, resource.saveTask(replacement).getStatus());
            verify(schedules).update(replacement);
            assertEquals(ResponseStatus.OK, resource.removeTask(1).getStatus());
        }
        verify(schedules, times(2)).delete(1);
    }
}
