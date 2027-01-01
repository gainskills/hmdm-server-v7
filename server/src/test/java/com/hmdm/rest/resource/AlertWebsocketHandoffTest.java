package com.hmdm.rest.resource;

import jakarta.websocket.RemoteEndpoint;
import jakarta.websocket.SendHandler;
import jakarta.websocket.SendResult;
import jakarta.websocket.Session;
import java.lang.reflect.Proxy;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AlertWebsocketHandoffTest {
    @Test
    void callbackAtSendReturnCannotLoseDrainOwnership() throws Exception {
        Class<?> type = Class.forName(AlertWebsocketEndpoint.class.getName() + "$SessionData");
        var constructor = type.getDeclaredConstructor();
        constructor.setAccessible(true);
        var enqueue = type.getDeclaredMethod("enqueueAndSend", Session.class, String.class);
        enqueue.setAccessible(true);
        try (var worker = Executors.newSingleThreadExecutor()) {
            for (int attempt = 0; attempt < 200_000; attempt++) {
                int spin = attempt % 128;
                Object data = constructor.newInstance();
                var sends = new AtomicInteger();
                var callback = new AtomicReference<Future<?>>();
                Session[] session = new Session[1];
                var remote = (RemoteEndpoint.Async) Proxy.newProxyInstance(getClass().getClassLoader(),
                        new Class<?>[]{RemoteEndpoint.Async.class}, (proxy, method, args) -> {
                            if (!method.getName().equals("sendText")) return null;
                            SendHandler handler = (SendHandler) args[1];
                            if (sends.incrementAndGet() == 1) {
                                enqueue.invoke(data, session[0], "second");
                                var entered = new CountDownLatch(1);
                                callback.set(worker.submit(() -> {
                                    entered.countDown();
                                    for (int n = 0; n < spin; n++) Thread.onSpinWait();
                                    handler.onResult(new SendResult());
                                }));
                                assertTrue(entered.await(5, TimeUnit.SECONDS));
                            } else handler.onResult(new SendResult());
                            return null;
                        });
                session[0] = (Session) Proxy.newProxyInstance(getClass().getClassLoader(),
                        new Class<?>[]{Session.class}, (proxy, method, args) -> switch (method.getName()) {
                            case "isOpen" -> true;
                            case "getAsyncRemote" -> remote;
                            default -> null;
                        });
                enqueue.invoke(data, session[0], "first");
                callback.get().get(5, TimeUnit.SECONDS);
                assertEquals(2, sends.get(), "A queued alert lost its sender at attempt " + attempt);
                enqueue.invoke(data, session[0], "third");
                assertEquals(3, sends.get(), "A finished callback left the queue stuck");
            }
        }
    }
}
