package com.hmdm.notification;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.hmdm.notification.persistence.NotificationDAO;
import com.hmdm.notification.persistence.domain.PushMessage;
import com.google.common.util.concurrent.Striped;
import jakarta.servlet.AsyncContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.Lock;

@Singleton
public class PushSenderPolling implements PushSender {
    private static final Logger log = LoggerFactory.getLogger(PushSenderPolling.class);

    private final NotificationDAO notificationDAO;
    private final ConcurrentHashMap<Integer, DeviceEntry> deviceIdMap = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<AsyncContext, DeviceEntry> deviceContextMap = new ConcurrentHashMap<>();
    private final Striped<Lock> deliveryLocks = Striped.lock(64);

    @Inject
    public PushSenderPolling(NotificationDAO notificationDAO) {
        this.notificationDAO = notificationDAO;
    }

    @Override
    public void init() {
        // Do nothing here
    }

    // Standalone plugin WARs have their own empty context map. They persist messages
    // for the core WAR to retrieve on the device's next poll.
    @Override
    public int send(PushMessage message) {
        Lock lock = deliveryLocks.get(message.getDeviceId());
        lock.lock();
        try {
        DeviceEntry deviceEntry = deviceIdMap.get(message.getDeviceId());
        if (deviceEntry == null || deviceEntry.completing.get()) {
            return notificationDAO.send(message);
        }
        // Serialize backlog claim through handoff, but leave context locks free for disconnects.
        List<PushMessage> pending = notificationDAO.getPendingMessagesForDelivery(message.getDeviceId());
        if (deliver(message.getDeviceId(), pending, message)) {
            return 0;
        }
        requeue(pending);
        return notificationDAO.send(message);
        } finally {
            lock.unlock();
        }
    }

    public void drainPending(int deviceId) {
        Lock lock = deliveryLocks.get(deviceId);
        lock.lock();
        try {
            DeviceEntry entry = deviceIdMap.get(deviceId);
            if (entry == null || entry.completing.get()) return;
            List<PushMessage> pending = notificationDAO.getPendingMessagesForDelivery(deviceId);
            if (!pending.isEmpty()) sendPending(deviceId, pending);
        } finally {
            lock.unlock();
        }
    }

    public void sendPending(int deviceId, List<PushMessage> messages) {
        if (!deliver(deviceId, messages, null)) {
            requeue(messages);
        }
    }

    private boolean deliver(int deviceId, List<PushMessage> pending, PushMessage message) {
        // Look up the active poll after the database read. If registration races
        // the claim, try its replacement once, only before any messages transfer.
        DeviceEntry entry = deviceIdMap.get(deviceId);
        if (entry == null) return false;
        if (!claim(entry, pending, message)) {
            DeviceEntry replacement = deviceIdMap.get(deviceId);
            if (replacement == null || replacement == entry || !claim(replacement, pending, message)) {
                return false;
            }
            entry = replacement;
        }
        completeSafely(entry);
        return true;
    }

    private boolean claim(DeviceEntry entry, List<PushMessage> pending, PushMessage message) {
        synchronized (entry.messages) {
            if (deviceIdMap.get(entry.deviceId) != entry || deviceContextMap.get(entry.context) != entry
                    || !entry.completing.compareAndSet(false, true)) {
                return false;
            }
            entry.messages.addAll(pending);
            if (message != null) {
                // Only IDs from the pending query may be restored on failure.
                entry.messages.add(message.getId() == null ? message :
                        new PushMessage(message.getMessageType(), message.getPayload(), entry.deviceId));
            }
            return true;
        }
    }

    public void timeout(AsyncContext context) {
        DeviceEntry entry = deviceContextMap.get(context);
        if (entry != null) {
            entry.completing.set(true);
            completeSafely(entry);
        } else {
            try {
                context.complete();
            } catch (IllegalStateException ignored) {
                // The container may have completed the request during cleanup.
            }
        }
    }

    private void completeSafely(DeviceEntry deviceEntry) {
        try {
            // A sender may own the batch without having called complete yet.
            // Timeout must issue completion or wait for the call in progress.
            synchronized (deviceEntry) {
                if (deviceEntry.completionIssued || deviceContextMap.get(deviceEntry.context) != deviceEntry) return;
                deviceEntry.completionIssued = true;
                deviceEntry.context.complete();
            }
        } catch (IllegalStateException e) {
            log.warn("AsyncContext for device {} already completed; re-queuing messages", deviceEntry.deviceId);
            requeue(detach(deviceEntry));
        }
    }

    public List<PushMessage> getPendingMessages(AsyncContext asyncContext) {
        DeviceEntry deviceEntry = deviceContextMap.get(asyncContext);
        List<PushMessage> result = new LinkedList<>();
        if (deviceEntry != null) {
            synchronized (deviceEntry.messages) {
                result.addAll(deviceEntry.messages);
                deviceEntry.messages.clear();
            }
        }
        return result;
    }

    public void register(Integer deviceId, AsyncContext asyncContext) {
        DeviceEntry deviceEntry = new DeviceEntry(deviceId, asyncContext);
        deviceContextMap.put(asyncContext, deviceEntry);
        DeviceEntry previous = deviceIdMap.put(deviceId, deviceEntry);
        if (previous != null && previous.context != asyncContext && previous.completing.compareAndSet(false, true)) {
            completeSafely(previous);
        }
    }

    public void unregister(AsyncContext context) {
        requeueAndUnregister(context);
    }

    public List<PushMessage> finish(AsyncContext context) {
        DeviceEntry entry = deviceContextMap.get(context);
        return entry == null ? List.of() : detach(entry);
    }

    private List<PushMessage> detach(DeviceEntry entry) {
        synchronized (entry.messages) {
            entry.completing.set(true);
            deviceContextMap.remove(entry.context, entry);
            deviceIdMap.remove(entry.deviceId, entry);
            List<PushMessage> messages = new ArrayList<>(entry.messages);
            entry.messages.clear();
            return messages;
        }
    }

    private void requeue(List<PushMessage> messages) {
        if (!messages.isEmpty()) notificationDAO.requeue(messages);
    }

    public void requeueAndUnregister(AsyncContext context) {
        requeue(finish(context));
    }

    public static class DeviceEntry {
        public final Integer deviceId;
        public final AsyncContext context;
        public final List<PushMessage> messages = new LinkedList<>();
        final AtomicBoolean completing = new AtomicBoolean(false);
        private boolean completionIssued;

        public DeviceEntry(Integer deviceId, AsyncContext context) {
            this.deviceId = deviceId;
            this.context = context;
        }
    }
}
