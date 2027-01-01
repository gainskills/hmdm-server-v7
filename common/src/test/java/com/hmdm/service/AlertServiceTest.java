package com.hmdm.service;

import com.hmdm.persistence.domain.Alert;
import jakarta.ws.rs.ProcessingException;
import jakarta.ws.rs.client.Client;
import jakarta.ws.rs.core.Response;
import org.glassfish.jersey.client.ClientConfig;
import org.glassfish.jersey.client.ClientRequest;
import org.glassfish.jersey.client.ClientResponse;
import org.glassfish.jersey.client.JerseyClient;
import org.glassfish.jersey.client.JerseyClientBuilder;
import org.glassfish.jersey.client.spi.AsyncConnectorCallback;
import org.glassfish.jersey.client.spi.Connector;
import org.junit.Test;

import java.util.concurrent.Future;

import static org.junit.Assert.*;

public class AlertServiceTest {
    private static final ThreadLocal<Fixture> ACTIVE = new ThreadLocal<>();

    @Test public void closesSuccessfulRequest() { check("ok", true); }
    @Test public void closesHttpFailure() { check("http", false); }
    @Test public void closesApplicationFailure() { check("application", false); }
    @Test public void closesUnreadableResponse() { check("read", false); }
    @Test public void closesFailedPost() { check("post", false); }

    private void check(String outcome, boolean expected) {
        Fixture active = new Fixture(outcome);
        ACTIVE.set(active);
        try {
            assertEquals(expected, new AlertService("http://fixture.invalid").sendAlert(new Alert()));
            assertEquals("Client must release its connector", 1, active.clientCloses);
            assertEquals("Created response must be closed", outcome.equals("post") ? 0 : 1, active.responseCloses);
        } finally {
            if (active.client != null) active.client.close();
            ACTIVE.remove();
        }
    }

    public static class FixtureBuilder extends JerseyClientBuilder {
        public FixtureBuilder() {
            Fixture active = ACTIVE.get();
            if (active != null) withConfig(new ClientConfig().connectorProvider((client, config) -> active));
        }

        @Override public JerseyClient build() {
            JerseyClient client = super.build();
            if (ACTIVE.get() != null) ACTIVE.get().client = client;
            return client;
        }
    }

    private static class Fixture implements Connector {
        final String outcome;
        Client client;
        int clientCloses;
        int responseCloses;

        Fixture(String outcome) { this.outcome = outcome; }

        @Override public ClientResponse apply(ClientRequest request) {
            assertEquals("POST", request.getMethod());
            assertEquals("/rest/internal/alert", request.getUri().getPath());
            if (outcome.equals("post")) throw new ProcessingException("fixture post failure");
            return new ClientResponse(outcome.equals("http") ? Response.Status.BAD_GATEWAY : Response.Status.OK, request) {
                @Override public <T> T readEntity(Class<T> type) {
                    if (outcome.equals("read")) throw new ProcessingException("fixture read failure");
                    return type.cast(outcome.equals("application")
                            ? com.hmdm.rest.json.Response.INTERNAL_ERROR() : com.hmdm.rest.json.Response.OK());
                }

                @Override public void close() {
                    responseCloses++;
                    super.close();
                }
            };
        }

        @Override public Future<?> apply(ClientRequest request, AsyncConnectorCallback callback) {
            throw new UnsupportedOperationException("Synchronous fixture only");
        }
        @Override public String getName() { return "alert-fixture"; }
        @Override public void close() { clientCloses++; }
    }
}
