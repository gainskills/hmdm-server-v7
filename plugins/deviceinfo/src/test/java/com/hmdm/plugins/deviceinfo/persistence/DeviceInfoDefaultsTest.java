package com.hmdm.plugins.deviceinfo.persistence;

import com.hmdm.event.CustomerCreatedEvent;
import com.hmdm.persistence.domain.Customer;
import com.hmdm.plugins.deviceinfo.persistence.domain.DeviceInfoPluginSettings;
import com.hmdm.plugins.deviceinfo.persistence.mapper.DeviceInfoMapper;
import java.util.HashMap;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DeviceInfoDefaultsTest {
    @Test
    @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "HMDM_TEST_PG_URL", matches = "jdbc:postgresql:.*")
    void postgresDefaultInsertCannotOverwriteAnExplicitSave() throws Exception {
        var config = new org.apache.ibatis.session.Configuration();
        config.addMapper(DeviceInfoMapper.class);
        try (var connection = java.sql.DriverManager.getConnection(System.getenv("HMDM_TEST_PG_URL"));
             var session = new org.apache.ibatis.session.SqlSessionFactoryBuilder().build(config).openSession(connection);
             var sql = connection.createStatement()) {
            sql.execute("""
                    CREATE TEMP TABLE plugin_deviceinfo_settings(id serial, customerId int,
                        dataPreservePeriod int, intervalMins int, sendData boolean,
                        CONSTRAINT plugin_deviceinfo_settings_customer_unique UNIQUE(customerId));
                    """);
            var mapper = session.getMapper(DeviceInfoMapper.class);
            var defaults = new DeviceInfoPluginSettings();
            defaults.setCustomerId(10);
            defaults.setSendData(true);
            mapper.insertDefaultPluginSettings(defaults);
            assertTrue(mapper.findPluginSettingsByCustomerId(10).isSendData());
            var saved = new DeviceInfoPluginSettings();
            saved.setCustomerId(10);
            saved.setIntervalMins(45);
            mapper.savePluginSettings(saved);
            mapper.insertDefaultPluginSettings(defaults);
            var result = mapper.findPluginSettingsByCustomerId(10);
            assertFalse(result.isSendData());
            assertEquals(45, result.getIntervalMins());
        }
    }

    @Test
    void missingDefaultsAreInitializedOnDeviceAccessAndRepeatedEventsKeepOptOut() {
        var rows = new HashMap<Integer, DeviceInfoPluginSettings>();
        DeviceInfoMapper mapper = mock(DeviceInfoMapper.class, call -> {
            switch (call.getMethod().getName()) {
                case "findPluginSettingsByCustomerId": return rows.get(call.getArgument(0));
                case "insertDefaultPluginSettings": {
                    DeviceInfoPluginSettings settings = call.getArgument(0);
                    rows.putIfAbsent(settings.getCustomerId(), settings);
                    return null;
                }
                case "savePluginSettings": {
                    DeviceInfoPluginSettings settings = call.getArgument(0);
                    rows.put(settings.getCustomerId(), settings);
                    return null;
                }
                default: return RETURNS_DEFAULTS.answer(call);
            }
        });
        var dao = new DeviceInfoSettingsDAO(mapper);
        var initialized = dao.getPluginSettings(10);
        assertNotNull(initialized);
        assertTrue(initialized.isSendData());
        assertEquals(15, initialized.getIntervalMins());
        var optOut = new DeviceInfoPluginSettings();
        optOut.setCustomerId(10);
        optOut.setIntervalMins(45);
        dao.savePluginSettingsUnsecure(optOut);
        var customer = new Customer();
        customer.setId(10);
        new CustomerCreatedEventListener(dao).onEvent(new CustomerCreatedEvent(customer));
        assertFalse(dao.getPluginSettings(10).isSendData());
        assertEquals(45, dao.getPluginSettings(10).getIntervalMins());
    }
}
