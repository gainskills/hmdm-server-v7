package com.hmdm.rest.resource;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.inject.Inject;
import com.google.inject.Injector;
import com.google.inject.Key;
import com.google.inject.name.Named;
import com.google.inject.name.Names;
import com.hmdm.persistence.UnsecureDAO;
import com.hmdm.persistence.domain.Alert;
import com.hmdm.persistence.domain.User;
import com.hmdm.session.DbSessionProvider;
import com.hmdm.session.IHmdmSession;
import com.hmdm.session.IHmdmSessionProvider;
import com.hmdm.session.NativeSessionProvider;
import jakarta.servlet.ServletContextEvent;
import jakarta.servlet.ServletContextListener;
import jakarta.servlet.http.HttpSession;
import jakarta.websocket.server.HandshakeRequest;
import jakarta.websocket.server.ServerEndpoint;
import jakarta.websocket.*;
import jakarta.websocket.server.ServerEndpointConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.function.Supplier;

@ServerEndpoint(
        value = "/ws/alerts",
        configurator = AlertWebsocketEndpoint.Configurator.class
)
public class AlertWebsocketEndpoint {
    // A logging service
    private static final Logger logger = LoggerFactory.getLogger(AlertWebsocketEndpoint.class);

    private static final String HTTP_SESSION_ATTR = "httpSession";
    private static final String DB_SESSION_ATTR = "dbSession";
    // How often an open subscription is checked again (logout, password change, lost permission)
    private static final long RECHECK_INTERVAL_MS = 60 * 1000;

    private final IHmdmSessionProvider sessionProvider;
    private final UnsecureDAO unsecureDAO;

    private static final ConcurrentHashMap<Session, SessionData> sessionMap =
            new ConcurrentHashMap<>();

    private static final int MAX_QUEUE_SIZE = 10_000;
    private static final int MAX_SESSION_PENDING_MESSAGES = 64;

    private static final BlockingQueue<Alert> queue =
            new LinkedBlockingQueue<>(MAX_QUEUE_SIZE);

    private static final ObjectMapper objectMapper =
            new ObjectMapper();

    private static volatile boolean running;
    private static Thread consumerThread;

    @Inject
    public AlertWebsocketEndpoint(@Named("session.class") IHmdmSessionProvider sessionProvider,
                                  UnsecureDAO unsecureDAO) {
        this.sessionProvider = sessionProvider;
        this.unsecureDAO = unsecureDAO;
    }

    @OnOpen
    public void onOpen(Session wsSession, EndpointConfig config) {
        HttpSession httpSession = (HttpSession)config.getUserProperties().get(HTTP_SESSION_ATTR);
        String dbSessionId = (String)config.getUserProperties().get(DB_SESSION_ATTR);
        logger.debug("Websocket client connected: " + wsSession.getId());

        // The session is looked up again on every check, so a logout ends the subscription
        Supplier<IHmdmSession> sessionLookup = null;
        if (sessionProvider instanceof NativeSessionProvider) {
            if (httpSession != null) {
                NativeSessionProvider nativeProvider = (NativeSessionProvider) sessionProvider;
                sessionLookup = () -> nativeProvider.getSession(httpSession);
            }
        } else if (sessionProvider instanceof DbSessionProvider) {
            if (dbSessionId != null) {
                DbSessionProvider dbProvider = (DbSessionProvider) sessionProvider;
                sessionLookup = () -> dbProvider.getSession(dbSessionId);
            }
        } else {
            logger.error("Unsupported sessionProvider type: " + sessionProvider.getClass());
        }

        User user = sessionLookup != null ? getAuthorizedUser(sessionLookup, unsecureDAO) : null;
        if (user != null) {
            SessionData sessionData = new SessionData(user, unsecureDAO, sessionLookup);
            sessionMap.put(wsSession, sessionData);
        } else {
            try {
                logger.warn("Unauthorized access to websocket endpoint: " + wsSession.getId());
                wsSession.close(new CloseReason(
                        CloseReason.CloseCodes.VIOLATED_POLICY,
                        "Unauthorized"
                ));
            } catch (IOException e) {
                logger.debug("Failed to close unauthorized websocket session {}", wsSession.getId(), e);
            }
        }
    }

    /**
     * <p>Checks the session like <code>AuthFilter</code> does and requires the <code>alerts</code> permission.</p>
     *
     * @return the user re-read from the database, or <code>null</code> if the session may not receive alerts
     *         (no session, 2FA pending, password reset, auth token changed by logout / password change, no permission).
     */
    private static User getAuthorizedUser(Supplier<IHmdmSession> sessionLookup, UnsecureDAO unsecureDAO) {
        try {
            IHmdmSession hmdmSession = sessionLookup.get();
            if (hmdmSession == null || hmdmSession.getUser() == null || hmdmSession.isTwoFactorNeeded()) {
                return null;
            }
            User sessionUser = hmdmSession.getUser();
            // Re-read user from the database to avoid cookie penetration
            User user = unsecureDAO.findById(sessionUser.getId());
            if (user == null || user.isPasswordReset() || user.getAuthToken() == null ||
                    !user.getAuthToken().equals(sessionUser.getAuthToken())) {
                return null;
            }
            boolean canViewAlerts = user.getUserRole() != null && (user.getUserRole().isSuperAdmin() ||
                    (user.getUserRole().getPermissions() != null && user.getUserRole().getPermissions().stream()
                            .anyMatch(p -> "alerts".equalsIgnoreCase(p.getName()))));
            return canViewAlerts ? user : null;
        } catch (RuntimeException e) {
            // E.g. an invalidated HTTP session
            return null;
        }
    }

    @OnClose
    public void onClose(Session session) {
        logger.debug("Websocket client disconnected: {}", session.getId());
        sessionMap.remove(session);
    }

    @OnError
    public void onError(Session session, Throwable error) {
        logger.debug("Websocket error for session {}", session != null ? session.getId() : "unknown", error);
        if (session != null) {
            sessionMap.remove(session);
        }
    }

    public static void start() {
        running = true;

        consumerThread = new Thread(() -> {
            while (running) {
                try {
                    Alert alert = queue.take();
                    broadcast(alert);

                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    running = false;

                } catch (Exception e) {
                    logger.error("Unexpected error in alerts websocket consumer loop", e);
                }
            }
        }, "events-websocket-consumer");
        consumerThread.setDaemon(true);

        consumerThread.start();
    }

    public static void stop() {
        AppInjectorProvider.setInjector(null);
        running = false;

        if (consumerThread != null) {
            consumerThread.interrupt();
        }

        for (Session session : sessionMap.keySet()) {
            try {
                if (session.isOpen()) {
                    session.close(new CloseReason(CloseReason.CloseCodes.GOING_AWAY, "Server shutting down"));
                }
            } catch (IOException e) {
                logger.debug("Failed to close websocket session {} during shutdown", session.getId(), e);
            }
        }
        sessionMap.clear();
        queue.clear();
    }

    public static void publish(Alert alert) {
        if (alert != null && !queue.offer(alert)) {
            logger.warn("Alerts websocket queue full ({}), dropping alert id={}", MAX_QUEUE_SIZE, alert.getId());
        }
    }

    private static void broadcast(Alert alert) throws Exception {
        String json = objectMapper.writeValueAsString(alert);

        long now = System.currentTimeMillis();
        sessionMap.forEach((session, data) -> {
            try {
                // Check the subscription again from time to time: logout, password change or lost permission end it
                if (now - data.lastCheck > RECHECK_INTERVAL_MS) {
                    User user = getAuthorizedUser(data.sessionLookup, data.unsecureDAO);
                    if (user == null) {
                        sessionMap.remove(session);
                        closeQuietly(session, CloseReason.CloseCodes.VIOLATED_POLICY, "Unauthorized");
                        return;
                    }
                    data.user = user;
                    data.lastCheck = now;
                }
                if (data.user.getCustomerId() == alert.getCustomerId() &&
                        data.user.getAlertLevel() <= alert.getLevel() &&
                        (data.user.isAllDevicesAvailable() ||
                        (alert.getDeviceId() != null && data.unsecureDAO.userHasDeviceAccess(data.user.getId(), alert.getDeviceId())))) {
                    if (session.isOpen()) {
                        data.enqueueAndSend(session, json);
                    } else {
                        sessionMap.remove(session, data);
                    }
                }
            } catch (Exception e) {
                logger.warn("Failed to deliver alert to websocket session {}", session.getId(), e);
                sessionMap.remove(session, data);
                closeQuietly(session, CloseReason.CloseCodes.UNEXPECTED_CONDITION, "Delivery error");
            }
        });
    }

    private static void closeQuietly(Session session, CloseReason.CloseCode code, String reason) {
        try {
            if (session.isOpen()) {
                session.close(new CloseReason(code, reason));
            }
        } catch (IOException e) {
            logger.debug("Failed to close websocket session {}", session.getId(), e);
        }
    }

    public static class AppInjectorProvider {

        private static volatile Injector injector;

        public static void setInjector(Injector injector) {
            AppInjectorProvider.injector = injector;
        }

        public static Injector getInjector() {
            return injector;
        }
    }

    public static class Configurator
            extends ServerEndpointConfig.Configurator {

        @Override
        public <T> T getEndpointInstance(Class<T> endpointClass)
                throws InstantiationException {

            Injector injector = AppInjectorProvider.getInjector();
            if (injector == null) {
                throw new InstantiationException("Application is not initialized");
            }
            return injector.getInstance(endpointClass);
        }

        @Override
        public boolean checkOrigin(String originHeaderValue) {
            if (originHeaderValue == null || originHeaderValue.isBlank()) {
                return false;
            }
            Injector injector = AppInjectorProvider.getInjector();
            if (injector == null) {
                return false;
            }
            try {
                String baseUrl = injector.getInstance(Key.get(String.class, Names.named("base.url")));
                if (baseUrl == null || baseUrl.isBlank()) {
                    return false;
                }
                java.net.URI base = java.net.URI.create(baseUrl.trim());
                java.net.URI origin = java.net.URI.create(originHeaderValue.trim());
                if (base.getScheme() == null || base.getHost() == null
                        || origin.getScheme() == null || origin.getHost() == null) {
                    return false;
                }
                int basePort = effectivePort(base);
                int originPort = effectivePort(origin);
                return base.getScheme().equalsIgnoreCase(origin.getScheme())
                        && base.getHost().equalsIgnoreCase(origin.getHost())
                        && basePort == originPort;
            } catch (Exception e) {
                logger.warn("Rejected WebSocket handshake from invalid origin: {}", originHeaderValue);
                return false;
            }
        }

        private static int effectivePort(java.net.URI uri) {
            if (uri.getPort() != -1) {
                return uri.getPort();
            }
            if ("https".equalsIgnoreCase(uri.getScheme())) {
                return 443;
            }
            if ("http".equalsIgnoreCase(uri.getScheme())) {
                return 80;
            }
            return -1;
        }

        @Override
        public void modifyHandshake(ServerEndpointConfig config,
                                    HandshakeRequest request,
                                    HandshakeResponse response) {

            HttpSession httpSession = (HttpSession) request.getHttpSession();
            if (httpSession != null) {
                config.getUserProperties().put(AlertWebsocketEndpoint.HTTP_SESSION_ATTR, httpSession);
            }
            List<String> cookieHeaders = request.getHeaders().entrySet().stream()
                    .filter(e -> "cookie".equalsIgnoreCase(e.getKey()))
                    .map(java.util.Map.Entry::getValue)
                    .filter(v -> v != null && !v.isEmpty())
                    .findFirst()
                    .orElse(null);
            if (cookieHeaders != null) {
                for (String header : cookieHeaders) {
                    String[] cookies = header.split(";");

                    for (String cookie : cookies) {
                        String[] pair = cookie.trim().split("=", 2);

                        if (pair.length == 2 && DbSessionProvider.COOKIE_NAME.equals(pair[0])) {
                            config.getUserProperties().put(AlertWebsocketEndpoint.DB_SESSION_ATTR, pair[1]);
                        }
                    }
                }
            }
        }
    }

    private static class SessionData {
        public User user;
        public UnsecureDAO unsecureDAO;
        // Looks up the HTTP session for re-checks, and the time of the last check
        public Supplier<IHmdmSession> sessionLookup;
        public long lastCheck;
        private final Deque<String> pendingMessages = new ArrayDeque<>();
        private boolean sending;
        public SessionData() {}
        public SessionData(User user, UnsecureDAO unsecureDAO, Supplier<IHmdmSession> sessionLookup) {
            this.user = user;
            this.unsecureDAO = unsecureDAO;
            this.sessionLookup = sessionLookup;
            this.lastCheck = System.currentTimeMillis();
        }

        void enqueueAndSend(Session session, String json) {
            String toSend = null;
            synchronized (this) {
                if (pendingMessages.size() >= MAX_SESSION_PENDING_MESSAGES) {
                    pendingMessages.pollFirst();
                }
                if (sending) {
                    pendingMessages.offerLast(json);
                    return;
                }
                sending = true;
                toSend = json;
            }
            sendNext(session, toSend);
        }

        private void sendNext(Session session, String initialMessage) {
            String message = initialMessage;
            while (message != null) {
                if (!session.isOpen()) {
                    clearPending();
                    sessionMap.remove(session, this);
                    return;
                }
                final java.util.concurrent.atomic.AtomicBoolean completedSync = new java.util.concurrent.atomic.AtomicBoolean(false);
                final java.util.concurrent.atomic.AtomicBoolean inSendCall = new java.util.concurrent.atomic.AtomicBoolean(true);
                final java.util.concurrent.atomic.AtomicReference<String> syncNext = new java.util.concurrent.atomic.AtomicReference<>();
                try {
                    session.getAsyncRemote().sendText(message, result -> {
                        if (!result.isOK()) {
                            logger.debug("Async websocket send failed for session {}", session.getId(), result.getException());
                            clearPending();
                            sessionMap.remove(session, this);
                            closeQuietly(session, CloseReason.CloseCodes.UNEXPECTED_CONDITION, "Send failed");
                            return;
                        }
                        String next;
                        synchronized (this) {
                            next = pendingMessages.pollFirst();
                            if (next == null) {
                                sending = false;
                                return;
                            }
                        }
                        if (inSendCall.get()) {
                            completedSync.set(true);
                            syncNext.set(next);
                        } else {
                            sendNext(session, next);
                        }
                    });
                } catch (RuntimeException e) {
                    clearPending();
                    sessionMap.remove(session, this);
                    closeQuietly(session, CloseReason.CloseCodes.UNEXPECTED_CONDITION, "Send error");
                    return;
                } finally {
                    inSendCall.set(false);
                }
                if (completedSync.get()) {
                    message = syncNext.get();
                } else {
                    return;
                }
            }
        }

        private synchronized void clearPending() {
            pendingMessages.clear();
            sending = false;
        }
    }
}
