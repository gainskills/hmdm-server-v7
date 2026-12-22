/*
 * Headwind MDM: Open Source Android MDM Software https://h-mdm.com
 *
 * Copyright (C) 2019 Headwind Solutions LLC (https://h-mdm.com)
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except in compliance with the License. You may obtain a
 * copy of the License at http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License is distributed on an "AS IS" BASIS, WITHOUT
 * WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the License for the specific language governing permissions and limitations
 * under the License.
 */

package com.hmdm.security.jwt;

import com.hmdm.persistence.domain.User;
import com.hmdm.util.CryptoUtil;
import com.hmdm.util.StringUtil;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtParser;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.MalformedJwtException;
import io.jsonwebtoken.UnsupportedJwtException;
import io.jsonwebtoken.security.Keys;
import io.jsonwebtoken.security.SignatureException;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import jakarta.inject.Singleton;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Date;
import javax.crypto.SecretKey;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>A provider for JWT tokens.</p>
 *
 * @author isv
 */
@Singleton
public class TokenProvider {

    /**
     * <p>A logger used for logging various events encountered during the lifecycle.</p>
     */
    private final Logger log = LoggerFactory.getLogger("JWTAuth");

    private static final String TOKEN_KEY = "token";

    /**
     * <p>A secret key used for JWT tokens generation.</p>
     */
    private final SecretKey signingKey;

    /**
     * <p>Thread-safe reusable parser configured with {@link #signingKey}.</p>
     */
    private final JwtParser jwtParser;

    /**
     * <p>A period validity of tokens.</p>
     */
    private final long tokenValidityInMilliseconds;

    /**
     * <p>A period validity of tokens with "Remember Me" option enabled..</p>
     */
    private final long tokenValidityInMillisecondsForRememberMe;

    /**
     * <p>Constructs new <code>TokenProvider</code> instance with specified configuration.</p>
     */
    @Inject
    public TokenProvider(
            @Named("jwt.secretkey") String jwtSecretKey,
            @Named("jwt.validity") String jwtValidity,
            @Named("jwt.validityrememberme") String jwtValidityForRememberMe) {
        long defaultValidity = 86400; // 24 hours
        long defaultValidityForRememberMe = 2592000; // 30 days
        String defaultSecretKey = CryptoUtil.randomHexString(40);
        String configuredSecretKey = StringUtil.resolveParameter(jwtSecretKey, null);
        if (configuredSecretKey != null) {
            defaultSecretKey = configuredSecretKey;
        } else {
            log.warn("jwt.secretkey is not configured; using an ephemeral random signing key for this JVM lifetime");
        }
        String configuredValidity = StringUtil.resolveParameter(jwtValidity, null);
        if (configuredValidity != null) {
            defaultValidity = Long.parseLong(configuredValidity);
        }
        String configuredValidityForRememberMe = StringUtil.resolveParameter(jwtValidityForRememberMe, null);
        if (configuredValidityForRememberMe != null) {
            defaultValidityForRememberMe = Long.parseLong(configuredValidityForRememberMe);
        }

        // Derive a 64-byte key via SHA-512 to ensure sufficient length for HS512 regardless of the input secret length
        byte[] keyBytes;
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-512");
            keyBytes = digest.digest(defaultSecretKey.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("SHA-512 not available", e);
        }
        this.signingKey = Keys.hmacShaKeyFor(keyBytes);
        this.jwtParser = Jwts.parser().verifyWith(this.signingKey).build();
        this.tokenValidityInMilliseconds = 1000L * defaultValidity;
        this.tokenValidityInMillisecondsForRememberMe = 1000L * defaultValidityForRememberMe;
    }

    /**
     * <p>Generates new JWT token for the specified authenticated principal.</p>
     *
     * @param user a representation of authenticated principal.
     * @param rememberMe an optional flag indicating if <code>Remember Me</code> option is enabled.
     *
     * @return a generated JWT token which can be used for further authentications of the specified principal.
     */
    public String createToken(User user, Boolean rememberMe) {
        long now = (new Date()).getTime();
        Date validity;
        if (Boolean.TRUE.equals(rememberMe)) {
            validity = new Date(now + this.tokenValidityInMillisecondsForRememberMe);
        } else {
            validity = new Date(now + this.tokenValidityInMilliseconds);
        }

        return Jwts.builder()
                .subject(user.getLogin())
                .claim(TOKEN_KEY, user.getAuthToken())
                .signWith(signingKey)
                .expiration(validity)
                .compact();
    }

    /**
     * <p>Parses the specified JWT token into authenticated principal.</p>
     *
     * @param jwtToken a JWT token to be parsed.
     *
     * @return an authenticated principal presentation constructed from the data provided by specified token.
     */
    User getAuthentication(String jwtToken) {
        return toUser(jwtParser.parseSignedClaims(jwtToken).getPayload());
    }

    /**
     * <p>Validates and parses the specified JWT token in a single verification pass.</p>
     *
     * @param jwtToken a JWT token to be verified and parsed.
     * @return an authenticated principal if the token is valid; {@code null} otherwise.
     */
    User parseValidToken(String jwtToken) {
        try {
            return toUser(jwtParser.parseSignedClaims(jwtToken).getPayload());
        } catch (SignatureException e) {
            log.info("Invalid JWT signature.");
            log.trace("Invalid JWT signature trace:", e);
        } catch (MalformedJwtException e) {
            log.info("Invalid JWT token.");
            log.trace("Invalid JWT token trace:", e);
        } catch (ExpiredJwtException e) {
            log.info("Expired JWT token.");
            log.trace("Expired JWT token trace:", e);
        } catch (UnsupportedJwtException e) {
            log.info("Unsupported JWT token.");
            log.trace("Unsupported JWT token trace:", e);
        } catch (IllegalArgumentException e) {
            log.info("JWT token compact of handler are invalid.");
            log.trace("JWT token compact of handler are invalid trace:", e);
        }
        return null;
    }

    private User toUser(Claims claims) {
        String login = claims.getSubject();
        Object tokenClaim = claims.get(TOKEN_KEY);
        if (login == null || tokenClaim == null) {
            throw new MalformedJwtException("Missing required JWT subject or token claim");
        }
        User user = new User();
        user.setLogin(login);
        user.setAuthToken(tokenClaim.toString());
        return user;
    }

    /**
     * <p>Validates the specified authentication token provided by the client.</p>
     *
     * @param jwtToken a JWT authentication token to be validated.
     *
     * @return <code>true</code> if specified token is valid; <code>false</code> otherwise.
     */
    boolean validateToken(String jwtToken) {
        return parseValidToken(jwtToken) != null;
    }
}
