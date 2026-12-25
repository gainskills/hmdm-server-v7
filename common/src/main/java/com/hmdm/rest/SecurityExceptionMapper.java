package com.hmdm.rest;

import com.hmdm.rest.json.Response;
import com.hmdm.security.SecurityException;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Provider
public class SecurityExceptionMapper implements ExceptionMapper<SecurityException> {
    private static final Logger logger = LoggerFactory.getLogger(SecurityExceptionMapper.class);

    @Override
    public jakarta.ws.rs.core.Response toResponse(SecurityException e) {
        logger.warn("Security access violation: {}", e.getMessage());
        return jakarta.ws.rs.core.Response.ok(Response.PERMISSION_DENIED())
                .type(MediaType.APPLICATION_JSON)
                .build();
    }
}
