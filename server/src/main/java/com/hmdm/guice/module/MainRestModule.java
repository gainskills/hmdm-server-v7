package com.hmdm.guice.module;

import com.google.inject.servlet.ServletModule;
import com.hmdm.rest.filter.ApiOriginFilter;
import com.hmdm.rest.filter.PrivateIPFilter;
import com.hmdm.rest.filter.PublicIPFilter;

/**
 * <p>A main module for REST API. Configures the common behavior for all resources.</p>
 *
 * @author isv
 */
public class MainRestModule extends ServletModule {

    /**
     * <p>Constructs new <code>MainRestModule</code> instance. This implementation does nothing.</p>
     */
    public MainRestModule() {
    }

    protected void configureServlets() {
        // Servlet filters are otherwise resolved lazily, after the installer's startup signal.
        this.bind(ApiOriginFilter.class).asEagerSingleton();
        // Network restrictions also apply to CORS preflight, before session/JWT authentication.
        this.filter("/rest/public/*").through(PublicIPFilter.class);
        this.filter("/rest/private/*").through(PrivateIPFilter.class);
        this.filter("/rest/*").through(ApiOriginFilter.class);
    }

}
