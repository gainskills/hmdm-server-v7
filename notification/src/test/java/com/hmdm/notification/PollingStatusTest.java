package com.hmdm.notification;

import com.hmdm.notification.persistence.NotificationDAO;
import com.hmdm.notification.persistence.domain.PushMessage;
import com.hmdm.notification.persistence.mapper.NotificationMapper;
import java.sql.DriverManager;
import java.util.List;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PollingStatusTest {
    @Test
    void onlyUnsavedCommandsNeedNewRows() {
        var mapper = mock(NotificationMapper.class);
        var dao = new NotificationDAO(mapper);
        var stored = new PushMessage("configUpdated", null, 7);
        stored.setId(41);
        var live = new PushMessage("runApp", null, 7);
        doAnswer(call -> { live.setId(42); return null; }).when(mapper).insertPushMessage(live);
        dao.requeue(List.of(stored, live));
        verify(mapper).restorePending(7, new Integer[]{41});
        verify(mapper).insertPushMessage(live);
        verify(mapper).insertPendingPush(42);
        verifyNoMoreInteractions(mapper);
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "HMDM_TEST_PG_URL", matches = "jdbc:postgresql:.*")
    void lostPollRestoresOriginalStatusAndIdForRedelivery() throws Exception {
        var config = new Configuration();
        config.addMapper(NotificationMapper.class);
        try (var connection = DriverManager.getConnection(System.getenv("HMDM_TEST_PG_URL"));
             var session = new SqlSessionFactoryBuilder().build(config).openSession(connection);
             var statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TEMP TABLE pushMessages(id serial primary key, deviceId int, messageType text, payload text);
                    CREATE TEMP TABLE pendingPushes(messageId int unique, status int, createTime bigint, sendTime bigint);
                    """);
            var dao = new NotificationDAO(session.getMapper(NotificationMapper.class));
            var sender = new PushSenderPolling(dao);
            int id = dao.send(new PushMessage("configUpdated", null, 7));
            var batch = dao.getPendingMessagesForDelivery(7);
            assertEquals(1, dao.getStatus(id));
            sender.sendPending(7, batch);
            assertEquals(0, dao.getStatus(id));
            try (var rows = statement.executeQuery("SELECT messageId, sendTime FROM pendingPushes")) {
                assertTrue(rows.next());
                assertEquals(id, rows.getInt(1));
                assertNull(rows.getObject(2));
                assertFalse(rows.next());
            }
            assertEquals(List.of(id), dao.getPendingMessagesForDelivery(7).stream().map(PushMessage::getId).toList());
            assertEquals(1, dao.getStatus(id));
        }
    }
}
