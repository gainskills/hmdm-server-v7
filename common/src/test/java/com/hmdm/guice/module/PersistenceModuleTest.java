package com.hmdm.guice.module;

import com.google.inject.Guice;
import com.google.inject.Stage;
import com.hmdm.persistence.mapper.DeviceMapper;
import jakarta.servlet.ServletContext;
import java.util.Collections;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PersistenceModuleTest {
    @Test
    void productionInjectorCanBindMappersWithNestedResultRecords() {
        var context = mock(ServletContext.class);
        var jdbc = Map.of("JDBC.driver", "org.postgresql.Driver", "JDBC.url", "jdbc:postgresql://localhost/test",
                "JDBC.username", "test", "JDBC.password", "");
        when(context.getInitParameterNames()).thenReturn(Collections.enumeration(jdbc.keySet()));
        jdbc.forEach((key, value) -> when(context.getInitParameter(key)).thenReturn(value));

        var injector = Guice.createInjector(Stage.PRODUCTION, new PersistenceModule(context));
        assertNotNull(injector.getInstance(DeviceMapper.class));
    }
}
