package com.hmdm.plugins.push.service;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.hmdm.plugins.push.persistence.PushDAO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.atomic.AtomicBoolean;

/** Single-instance bounded orchestration; DAO calls own the short batch transactions. */
@Singleton
public class PushRetentionService {
    private static final Logger audit = LoggerFactory.getLogger("AuditLogger");
    private final PushDAO dao;
    private final AtomicBoolean running = new AtomicBoolean();
    private int lastTenant;

    @Inject public PushRetentionService(PushDAO dao) { this.dao = dao; }

    public void runCleanup() {
        if (!running.compareAndSet(false, true)) return;
        int start = lastTenant;
        boolean wrapped = false;
        int examined = 0;
        int batches = 0;
        long now = System.currentTimeMillis();
        try {
            while (examined < 1000 && batches < 100 && !Thread.currentThread().isInterrupted()) {
                var tenants = dao.findEnabledRetentionTenants(lastTenant, Math.min(100, 1000 - examined));
                if (tenants.isEmpty()) {
                    if (wrapped || start == 0) { lastTenant = 0; break; }
                    lastTenant = 0;
                    wrapped = true;
                    continue;
                }
                for (int customerId : tenants) {
                    if (wrapped && customerId > start) return;
                    if (examined >= 1000 || batches >= 100 || Thread.currentThread().isInterrupted()) return;
                    int deleted = 0;
                    long cutoff = 0;
                    String outcome = "success";
                    examined++;
                    lastTenant = customerId; // Even policy-read/delete failures must yield to the next tenant.
                    try {
                        while (batches < 100 && !Thread.currentThread().isInterrupted()) {
                            var settings = dao.getRetentionSettings(customerId);
                            if (Thread.currentThread().isInterrupted()) break;
                            if (!settings.isAutoCleanup() || settings.getRetentionDays() == null
                                    || settings.getRetentionDays() <= 0) { outcome = "disabled"; break; }
                            cutoff = now - settings.getRetentionDays() * 86400000L;
                            batches++;
                            int count = dao.deleteHistoryBatch(customerId, cutoff, 500);
                            deleted += count;
                            if (count < 500) break;
                        }
                        if (Thread.currentThread().isInterrupted()) outcome = "interrupted";
                    } catch (RuntimeException e) {
                        outcome = "failed";
                    }
                    audit.info("Push cleanup actor=system customerId={} cutoff={} deletedCount={} outcome={}",
                            customerId, cutoff, deleted, outcome);
                }
            }
        } catch (RuntimeException e) {
            audit.warn("Push cleanup actor=system lastCustomerId={} examinedTenants={} batches={} outcome=failed",
                    lastTenant, examined, batches);
        } finally {
            running.set(false);
        }
    }
}
