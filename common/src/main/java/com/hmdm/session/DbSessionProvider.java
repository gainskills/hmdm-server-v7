package com.hmdm.session;

import com.hmdm.persistence.SessionDAO;
import com.hmdm.persistence.domain.Session;
import com.hmdm.util.CryptoUtil;
import jakarta.inject.Inject;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

// Provider class for DBSession, to be injected in all classes using IHmdmSession
public class DbSessionProvider implements IHmdmSessionProvider {
    private final static Map<String, DbSession> sessions = new ConcurrentHashMap<>();
    public static final String COOKIE_NAME = "hsid";
    static final long SYNC_INTERVAL_MS = 10 * 1000;
    static final long STALE_SESSION_AGE_MS = 86400 * 1000;
    private static final int ID_LENGTH = 16;

    SessionDAO sessionDAO;

    @Inject
    public DbSessionProvider(SessionDAO sessionDAO) {
        this.sessionDAO = sessionDAO;
    }

    @Override
    public IHmdmSession getSession(HttpServletRequest request) {
        String sessionId = getSessionId(request);
        if (sessionId != null) {
            DbSession session = sessions.get(sessionId);
            if (session != null && session.validate()) {
                return session;
            }
            Session dbSession = sessionDAO.query(sessionId);
            if (dbSession != null) {
                session = new DbSession(this, dbSession);
                sessions.put(sessionId, session);
                return session;
            }
        }
        return null;
    }

    @Override
    public IHmdmSession getOrCreateSession(HttpServletRequest request,
                                           HttpServletResponse response,
                                           boolean forceNew) {
        String existingCookieId = getSessionId(request);
        String sessionId = existingCookieId;
        boolean issueCookie = false;

        if (sessionId == null || forceNew) {
            sessionId = CryptoUtil.randomString(ID_LENGTH);
            issueCookie = true;
        } else {
            // Prevent session fixation: reuse client-supplied ID only if it already exists in cache or DB
            DbSession cached = sessions.get(sessionId);
            if (cached != null && cached.validate()) {
                return cached;
            }
            Session existingDb = sessionDAO.query(sessionId);
            if (existingDb != null) {
                DbSession session = new DbSession(this, existingDb);
                sessions.put(sessionId, session);
                return session;
            }
            sessionId = CryptoUtil.randomString(ID_LENGTH);
            issueCookie = true;
        }

        if (issueCookie) {
            Cookie cookie = new Cookie(COOKIE_NAME, sessionId);
            cookie.setPath("/");
            // Not readable by scripts; sent over HTTPS only when the request came over HTTPS
            cookie.setHttpOnly(true);
            cookie.setSecure(isSecureRequest(request));
            cookie.setAttribute("SameSite", "Lax");
            response.addCookie(cookie);
        }
        final String sessionIdFinal = sessionId;
        return sessions.computeIfAbsent(sessionId, newSid -> new DbSession(this, sessionIdFinal));
    }

    @Override
    public void invalidateSession(HttpServletRequest request, HttpServletResponse response) {
        String sessionId = getSessionId(request);
        if (sessionId != null) {
            DbSession existing = sessions.remove(sessionId);
            if (existing != null) {
                existing.invalidate();
            } else {
                sessionDAO.delete(sessionId);
            }
        }
        Cookie cookie = new Cookie(COOKIE_NAME, "");
        cookie.setPath("/");
        cookie.setMaxAge(0);
        // Same flags as the session cookie, so the browser replaces it
        cookie.setHttpOnly(true);
        cookie.setSecure(isSecureRequest(request));
        cookie.setAttribute("SameSite", "Lax");
        response.addCookie(cookie);
    }

    private static boolean isSecureRequest(HttpServletRequest request) {
        if (request.isSecure()) {
            return true;
        }
        String forwardedProto = request.getHeader("X-Forwarded-Proto");
        return forwardedProto != null && "https".equalsIgnoreCase(forwardedProto.trim());
    }

    @Override
    public void collectGarbage() {
        long cutoff = System.currentTimeMillis() - DbSessionProvider.STALE_SESSION_AGE_MS;
        sessionDAO.collectGarbage(cutoff);
        sessions.entrySet().removeIf(entry -> entry.getValue().isExpired(cutoff));
    }

    public IHmdmSession getSession(String sessionId) {
        Session dbSession = sessionDAO.query(sessionId);
        if (dbSession != null) {
            return new DbSession(this, dbSession);
        } else {
            return null;
        }
    }

    // Remove the invalid session after validation
    void removeSession(String sessionId) {
        sessions.remove(sessionId);
    }

    // Helper method: get session ID from request cookies
    private String getSessionId(HttpServletRequest req) {
        if (req.getCookies() == null) {
            return null;
        }

        for (Cookie c : req.getCookies()) {
            if (COOKIE_NAME.equals(c.getName())) {
                return c.getValue();
            }
        }

        return null;
    }

}
