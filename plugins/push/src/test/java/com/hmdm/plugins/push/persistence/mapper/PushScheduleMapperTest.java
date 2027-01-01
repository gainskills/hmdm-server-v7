package com.hmdm.plugins.push.persistence.mapper;

import com.hmdm.notification.PushService;
import com.hmdm.notification.persistence.domain.PushMessage;
import com.hmdm.persistence.UnsecureDAO;
import com.hmdm.persistence.domain.Device;
import com.hmdm.persistence.domain.User;
import com.hmdm.plugins.push.guice.module.PushScheduleTaskModule;
import com.hmdm.plugins.push.persistence.PushDAO;
import com.hmdm.plugins.push.persistence.PushScheduleDAO;
import com.hmdm.plugins.push.persistence.domain.PluginPushMessage;
import com.hmdm.plugins.push.persistence.domain.PluginPushSchedule;
import com.hmdm.plugins.push.rest.json.PushScheduleFilter;
import com.hmdm.security.SecurityContext;
import java.sql.DriverManager;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.function.Consumer;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PushScheduleMapperTest {
    @Test
    void bothQueriesScopeEveryJoinedTargetToTheScheduleCustomer() {
        var config = new Configuration();
        config.addMapper(PushScheduleMapper.class);
        var filter = new PushScheduleFilter();
        filter.setMessageFilter("%target%");
        for (String method : List.of("findAll", "countAll")) {
            String sql = config.getMappedStatement(PushScheduleMapper.class.getName() + "." + method)
                    .getBoundSql(filter).getSql().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
            assertTrue(sql.contains("where tasks.customerid = ?"), sql);
            assertTrue(sql.contains("userdevicegroupsaccess"), sql);
            for (String table : List.of("devices", "groups", "configurations")) {
                assertTrue(sql.contains("and " + table + ".customerid = tasks.customerid"), sql);
            }
            if (method.equals("findAll")) assertTrue(sql.contains("order by tasks.id"), sql);
        }
    }

    @Test
    void listAndCountReuseTheSameFilterWithoutAddingWildcardsTwice() {
        var mapper = mock(PushScheduleMapper.class);
        var dao = new PushScheduleDAO(mapper);
        var user = new User();
        user.setId(42);
        user.setCustomerId(10);
        SecurityContext.init(user);
        try {
            for (String term : List.of(" alert ", "%alert", "alert%", "%alert%", "%%alert%%", "   ")) {
                var filter = new PushScheduleFilter();
                filter.setMessageFilter(term);
                String expected = term.isBlank() ? null : "%alert%";
                dao.findAll(filter);
                assertEquals(expected, filter.getMessageFilter());
                assertEquals(10, filter.getCustomerId());
                assertEquals(42, filter.getUserId());
                dao.countAll(filter);
                assertEquals(expected, filter.getMessageFilter());
                verify(mapper).findAll(filter);
                verify(mapper).countAll(filter);
            }
        } finally {
            SecurityContext.release();
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "HMDM_TEST_PG_URL", matches = "jdbc:postgresql:.*")
    void countAndRowsIgnoreForeignTargetsInLegacySchedules() throws Exception {
        var config = new Configuration();
        config.addMapper(PushScheduleMapper.class);
        try (var connection = DriverManager.getConnection(System.getenv("HMDM_TEST_PG_URL"));
             var session = new SqlSessionFactoryBuilder().build(config).openSession(connection);
             var statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TEMP TABLE users(id int, allDevicesAvailable boolean);
                    CREATE TEMP TABLE deviceGroups(deviceId int, groupId int);
                    CREATE TEMP TABLE userDeviceGroupsAccess(userId int, groupId int);
                    CREATE TEMP TABLE devices(id int, customerId int, number text);
                    CREATE TEMP TABLE groups(id int, customerId int, name text);
                    CREATE TEMP TABLE configurations(id int, customerId int, name text);
                    CREATE TEMP TABLE plugin_push_schedule(id int, customerId int, scope text,
                        deviceId int, groupId int, configurationId int, messageType text, payload text, comment text);
                    INSERT INTO users VALUES (1, true), (2, false);
                    INSERT INTO devices VALUES (1,10,'own'),(2,20,'foreign');
                    INSERT INTO groups VALUES (2,20,'foreign');
                    INSERT INTO deviceGroups VALUES (1,2);
                    INSERT INTO userDeviceGroupsAccess VALUES (2,2);
                    INSERT INTO configurations VALUES (2,20,'foreign');
                    INSERT INTO plugin_push_schedule(id,customerId,scope,deviceId,groupId,configurationId)
                        VALUES (1,10,'device',1,0,0),(2,10,'device',2,2,2);
                    """);
            var mapper = session.getMapper(PushScheduleMapper.class);
            var filter = new PushScheduleFilter();
            filter.setCustomerId(10);
            filter.setUserId(1);
            filter.setMessageFilter("%foreign%");
            assertEquals(0, mapper.countAll(filter));
            assertEquals(0, mapper.findAll(filter).size());
            filter.setMessageFilter("%own%");
            assertEquals(1, mapper.countAll(filter));
            assertEquals(1, mapper.findAll(filter).size());
            filter.setUserId(2);
            assertEquals(0, mapper.countAll(filter));
            assertEquals(0, mapper.findAll(filter).size());
        }
    }

    @Test
    void scheduledAllScopeClearAppDataBitmasksMatchLeadingZeroMinuteAndDispatch() throws Exception {
        var mapper = mock(PushScheduleMapper.class);
        var dao = new PushScheduleDAO(mapper);
        var user = new User();
        user.setId(1);
        user.setCustomerId(10);

        String payload = """
                { "pkgs": [ "com.netflix.ninja", "com.google.android.videos", "com.google.android.youtube.tv" ] }""";
        var task = new PluginPushSchedule();
        task.setId(3);
        task.setCustomerId(10);
        task.setScope("all");
        task.setMessageType("clearAppData");
        task.setPayload(payload);
        task.setMin("01");
        task.setHour("14");
        task.setDay("*");
        task.setWeekday("*");
        task.setMonth("*");

        SecurityContext.init(user);
        try {
            dao.insert(task);
        } finally {
            SecurityContext.release();
        }
        assertEquals(60, task.getMinBit().length());
        assertEquals('1', task.getMinBit().charAt(1));
        assertEquals(24, task.getHourBit().length());
        assertEquals('1', task.getHourBit().charAt(14));
        assertEquals("1".repeat(31), task.getDayBit());
        assertEquals("1".repeat(7), task.getWeekdayBit());
        assertEquals("1".repeat(12), task.getMonthBit());

        Calendar cal = Calendar.getInstance(TimeZone.getTimeZone("Pacific/Auckland"));
        cal.set(2026, Calendar.DECEMBER, 30, 14, 1, 5);
        dao.findMatchingTime(cal);
        var minMask = ArgumentCaptor.forClass(String.class);
        var hourMask = ArgumentCaptor.forClass(String.class);
        var dayMask = ArgumentCaptor.forClass(String.class);
        var weekdayMask = ArgumentCaptor.forClass(String.class);
        var monthMask = ArgumentCaptor.forClass(String.class);
        verify(mapper).findMatchingTime(minMask.capture(), hourMask.capture(), dayMask.capture(),
                weekdayMask.capture(), monthMask.capture());
        assertEquals(task.getMinBit(), minMask.getValue());
        assertEquals(task.getHourBit(), hourMask.getValue());
        assertEquals(31, dayMask.getValue().length());
        assertEquals(7, weekdayMask.getValue().length());
        assertEquals(12, monthMask.getValue().length());

        var pushDAO = mock(PushDAO.class);
        var unsecureDAO = mock(UnsecureDAO.class);
        var pushService = mock(PushService.class);
        var scheduleDAO = mock(PushScheduleDAO.class);
        when(scheduleDAO.findMatchingTime(any(Calendar.class))).thenReturn(List.of(task));
        doAnswer(inv -> {
            Device device = new Device();
            device.setId(55);
            device.setNumber("DEV-55");
            inv.<Consumer<Device>>getArgument(3).accept(device);
            return null;
        }).when(unsecureDAO).forEachScheduledPushTarget(eq(10), isNull(), isNull(), any());

        var module = new PushScheduleTaskModule(pushDAO, unsecureDAO, scheduleDAO, pushService, null);
        module.sendScheduledMessages();

        var savedMsg = ArgumentCaptor.forClass(PluginPushMessage.class);
        verify(pushDAO).insertRawMessage(savedMsg.capture());
        assertEquals("clearAppData", savedMsg.getValue().getMessageType());
        assertEquals(payload, savedMsg.getValue().getPayload());
        assertEquals(55, savedMsg.getValue().getDeviceId());
        assertEquals(10, savedMsg.getValue().getCustomerId());

        var sentMsg = ArgumentCaptor.forClass(PushMessage.class);
        verify(pushService).send(sentMsg.capture(), any(Device.class));
        assertEquals("clearAppData", sentMsg.getValue().getMessageType());
        assertEquals(payload, sentMsg.getValue().getPayload());
    }
}
