package com.hmdm.plugins.push.service;

import com.google.inject.AbstractModule;
import com.google.inject.Guice;
import com.hmdm.plugin.persistence.PluginDAO;
import com.hmdm.plugins.push.guice.module.PushTaskModule;
import com.hmdm.plugins.push.persistence.PushDAO;
import com.hmdm.plugins.push.persistence.domain.PushRetentionSettings;
import com.hmdm.security.SecurityContext;
import com.hmdm.util.BackgroundTaskRunnerService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PushRetentionServiceTest {
    private final PushDAO dao = mock(PushDAO.class);
    private final PushRetentionService service = new PushRetentionService(dao);

    private PushRetentionSettings policy(boolean enabled) {
        var settings = new PushRetentionSettings();
        settings.setAutoCleanup(enabled);
        settings.setRetentionDays(enabled ? 7 : null);
        return settings;
    }

    private void tenants(int... ids) {
        when(dao.findEnabledRetentionTenants(anyInt(), anyInt())).thenAnswer(inv ->
                IntStream.of(ids).filter(id -> id > (int) inv.getArgument(0))
                        .limit((int) inv.getArgument(1)).boxed().toList());
    }

    @Test void shutdownDuringPolicyReadPreventsAnotherDelete() {
        tenants(10);
        when(dao.getRetentionSettings(10)).thenAnswer(inv -> {
            Thread.currentThread().interrupt();
            return policy(true);
        });
        try {
            service.runCleanup();
            verify(dao, never()).deleteHistoryBatch(anyInt(), anyLong(), anyInt());
        } finally {
            Thread.interrupted();
        }
    }

    @Test void missingPoliciesNeverDeleteAndWorkerNeedsNoAuthenticatedUser() {
        SecurityContext.release();
        tenants(10);
        when(dao.getRetentionSettings(10)).thenAnswer(inv -> {
            assertNull(SecurityContext.get());
            return policy(false);
        });
        service.runCleanup();
        verify(dao, never()).deleteHistoryBatch(anyInt(), anyLong(), anyInt());
    }

    @Test void disableBetweenBatchesStopsSubsequentDeletion() {
        tenants(10);
        when(dao.getRetentionSettings(10)).thenReturn(policy(true), policy(false));
        when(dao.deleteHistoryBatch(eq(10), anyLong(), eq(500))).thenReturn(500);
        service.runCleanup();
        verify(dao, times(1)).deleteHistoryBatch(eq(10), anyLong(), eq(500));
    }

    @Test void policyReadAndBatchFailuresAreIsolatedAndCursorAdvances() {
        tenants(10, 20, 30);
        when(dao.getRetentionSettings(10)).thenThrow(new IllegalStateException("private-record-content"));
        when(dao.getRetentionSettings(20)).thenReturn(policy(true));
        when(dao.getRetentionSettings(30)).thenReturn(policy(true));
        when(dao.deleteHistoryBatch(eq(20), anyLong(), eq(500))).thenThrow(new IllegalStateException());
        service.runCleanup();
        verify(dao).deleteHistoryBatch(eq(30), anyLong(), eq(500));
    }

    @Test void hundredBatchBudgetResumesAtNextTenantAndEventuallyWraps() {
        tenants(10, 20);
        when(dao.getRetentionSettings(anyInt())).thenReturn(policy(true));
        when(dao.deleteHistoryBatch(eq(10), anyLong(), eq(500))).thenReturn(500);
        service.runCleanup();
        verify(dao, times(100)).deleteHistoryBatch(eq(10), anyLong(), eq(500));
        verify(dao, never()).deleteHistoryBatch(eq(20), anyLong(), anyInt());
        service.runCleanup();
        verify(dao).deleteHistoryBatch(eq(20), anyLong(), eq(500));
        verify(dao, times(199)).deleteHistoryBatch(eq(10), anyLong(), eq(500));
    }

    @Test void thousandTenantBudgetUsesFinitePagesAndContinuesFairlyAfterPolicyFailures() {
        tenants(IntStream.rangeClosed(1, 1002).toArray());
        when(dao.getRetentionSettings(anyInt())).thenThrow(new IllegalStateException());
        service.runCleanup();
        verify(dao, times(1000)).getRetentionSettings(anyInt());
        verify(dao, times(10)).findEnabledRetentionTenants(anyInt(), eq(100));
        service.runCleanup();
        var order = inOrder(dao);
        order.verify(dao).getRetentionSettings(1000);
        order.verify(dao).getRetentionSettings(1001);
        order.verify(dao).getRetentionSettings(1002);
        order.verify(dao, atLeastOnce()).getRetentionSettings(1);
    }

    @Test void overlapIsRejectedAndInterruptionStopsBeforeAnotherBatch() throws Exception {
        tenants(10);
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(dao.getRetentionSettings(10)).thenReturn(policy(true));
        when(dao.deleteHistoryBatch(eq(10), anyLong(), eq(500))).thenAnswer(inv -> {
            entered.countDown();
            assertTrue(release.await(5, TimeUnit.SECONDS));
            Thread.currentThread().interrupt();
            return 500;
        });
        var worker = new Thread(service::runCleanup);
        worker.start();
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            service.runCleanup();
        } finally { release.countDown(); worker.join(5000); }
        assertFalse(worker.isAlive());
        verify(dao, times(1)).deleteHistoryBatch(eq(10), anyLong(), eq(500));
        reset(dao);
        service.runCleanup(); // finally released admission after the interrupted run
        verify(dao, atLeastOnce()).findEnabledRetentionTenants(anyInt(), anyInt());
    }

    @Test void pageReadFailureReleasesAdmissionAndPreInterruptedRunDoesNoWork() {
        when(dao.findEnabledRetentionTenants(anyInt(), anyInt())).thenThrow(new IllegalStateException());
        service.runCleanup(); service.runCleanup();
        verify(dao, times(2)).findEnabledRetentionTenants(anyInt(), anyInt());
        reset(dao);
        Thread.currentThread().interrupt();
        try { service.runCleanup(); verifyNoInteractions(dao); }
        finally { Thread.interrupted(); }
    }

    @Test void injectorInitializesExactlyOneDailyTaskAndDoesNotRunItInlineOnRejection() {
        var runner = mock(BackgroundTaskRunnerService.class);
        var plugin = mock(PluginDAO.class);
        var worker = mock(PushRetentionService.class);
        var injector = Guice.createInjector(new AbstractModule() {
            @Override protected void configure() {
                bind(PluginDAO.class).toInstance(plugin);
                bind(BackgroundTaskRunnerService.class).toInstance(runner);
                bind(PushRetentionService.class).toInstance(worker);
            }
        });
        when(runner.submitFixedDelayTask(any(), eq(1L), eq(24L), eq(TimeUnit.HOURS)))
                .thenThrow(new RejectedExecutionException());
        injector.getInstance(PushTaskModule.class).init();
        injector.getInstance(PushTaskModule.class).init();
        verify(runner, times(1)).submitFixedDelayTask(any(), eq(1L), eq(24L), eq(TimeUnit.HOURS));
        verifyNoInteractions(worker);
    }

    @Test void sharedSchedulerRejectsAfterShutdown() {
        var runner = new BackgroundTaskRunnerService();
        runner.shutdown();
        var runs = new AtomicInteger();
        assertThrows(RejectedExecutionException.class,
                () -> runner.submitFixedDelayTask(runs::incrementAndGet, 1, 24, TimeUnit.HOURS));
        assertEquals(0, runs.get());
    }
}
