package com.hmdm.notification;

import com.hmdm.notification.persistence.NotificationDAO;
import com.hmdm.notification.persistence.domain.PushMessage;
import jakarta.servlet.AsyncContext;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PushSenderPollingTest {
    private final NotificationDAO dao = mock(NotificationDAO.class);
    private final PushSenderPolling sender = new PushSenderPolling(dao);
    private final AsyncContext context = mock(AsyncContext.class);
    private final PushMessage pending = new PushMessage();
    private final PushMessage incoming = new PushMessage();

    @Test
    void timeoutCompletesAnUntrackedContextAndToleratesAnAlreadyClosedOne() {
        sender.timeout(context);
        verify(context).complete();
        AsyncContext closed = mock(AsyncContext.class);
        doThrow(new IllegalStateException()).when(closed).complete();
        assertDoesNotThrow(() -> sender.timeout(closed));
        verify(closed).complete();
        verifyNoInteractions(dao);
    }

    @Test
    void disconnectDuringReadSavesBothCommandsExactlyOnce() {
        sender.register(0, context);
        when(dao.getPendingMessagesForDelivery(0)).thenAnswer(call -> {
            sender.requeueAndUnregister(context);
            return List.of(pending);
        });
        when(dao.send(incoming)).thenReturn(19);
        assertEquals(19, sender.send(incoming));
        verify(dao).requeue(List.of(pending));
        verify(dao, never()).send(pending);
        verify(dao).send(incoming);
        verify(context, never()).complete();
    }

    @Test
    void onErrorAndFailedCompletionCannotRequeueTwice() {
        sender.register(0, context);
        doAnswer(call -> {
            sender.requeueAndUnregister(context);
            throw new IllegalStateException();
        }).when(context).complete();
        sender.sendPending(0, List.of(pending));
        verify(dao).requeue(List.of(pending));
        verify(dao, never()).send(pending);
        assertTrue(sender.finish(context).isEmpty());
    }

    @Test
    void oldContextCannotRemoveNewPollAndTimeoutCannotCompleteTwice() {
        AsyncContext next = mock(AsyncContext.class);
        sender.register(0, context);
        sender.register(0, next);
        verify(context).complete();
        sender.finish(context);
        sender.sendPending(0, List.of(pending));
        sender.timeout(next);
        verify(next).complete();
        assertEquals(List.of(pending), sender.finish(next));
        assertTrue(sender.finish(next).isEmpty());
        verifyNoInteractions(dao);
    }

    @Test
    void reconnectDuringReadDeliversToReplacementPollWithoutWaitingForNextRequest() {
        AsyncContext next = mock(AsyncContext.class);
        sender.register(0, context);
        when(dao.getPendingMessagesForDelivery(0)).thenAnswer(call -> {
            sender.register(0, next);
            sender.finish(context);
            return List.of(pending);
        });
        assertEquals(0, sender.send(incoming));
        verify(context).complete();
        verify(next).complete();
        assertEquals(List.of(pending, incoming), sender.finish(next));
        verify(dao, never()).send(any());
    }

    @Test
    void timeoutCanIssueCompletionWhileSenderIsStillCopyingClaimedMessages() throws Exception {
        var copying = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        var batch = new ArrayList<PushMessage>(List.of(pending)) {
            @Override public Object[] toArray() {
                copying.countDown();
                try {
                    assertTrue(resume.await(5, TimeUnit.SECONDS));
                } catch (InterruptedException e) {
                    throw new AssertionError(e);
                }
                return super.toArray();
            }
        };
        sender.register(0, context);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var sending = executor.submit(() -> sender.sendPending(0, batch));
            try {
                assertTrue(copying.await(5, TimeUnit.SECONDS));
                sender.timeout(context);
                verify(context).complete();
            } finally {
                resume.countDown();
            }
            sending.get(5, TimeUnit.SECONDS);
        }
        verify(context, times(1)).complete();
        assertEquals(List.of(pending), sender.finish(context));
    }
}
