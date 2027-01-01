package com.hmdm.plugins.devicelog.persistence;

import com.hmdm.plugins.devicelog.model.DeviceLogRecord;
import com.hmdm.plugins.devicelog.model.DeviceLogRule;
import com.hmdm.plugins.devicelog.rest.json.DeviceLogFilter;
import com.hmdm.plugins.devicelog.rest.json.AppliedDeviceLogRule;
import com.hmdm.plugins.devicelog.rest.json.UploadedDeviceLogRecord;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DeviceLogCompatibilityTest {
    @Test
    void recognizesProvidersImplementingThePreviousIdContract() {
        class Legacy implements DeviceLogDAO {
            public List<DeviceLogRecord> findAll(DeviceLogFilter filter) { return List.of(); }
            public long countAll(DeviceLogFilter filter) { return 0; }
            public List<AppliedDeviceLogRule> getDeviceLogRules(String number) { return List.of(); }
            public int insertDeviceLogRecords(String number, String ip, List<UploadedDeviceLogRecord> logs) { return 0; }
        }
        assertFalse(new Legacy().supportsIdentityBoundUploads());
        var previous = new Legacy() {
            public int insertDeviceLogRecords(String number, int id, int customer, String ip, List<UploadedDeviceLogRecord> logs) {
                assertEquals("phone", number);
                assertEquals(5, id);
                assertEquals(7, customer);
                return logs.size();
            }
        };
        assertTrue(previous.supportsIdentityBoundUploads());
        assertEquals(1, previous.insertDeviceLogRecords("phone", 5, 7, "ip", List.of(new UploadedDeviceLogRecord())));
        assertTrue(new Legacy() {
            public int insertDeviceLogRecords(int id, int customer, String ip, List<UploadedDeviceLogRecord> logs) {
                return logs.size();
            }
        }.supportsIdentityBoundUploads());
    }

    @Test
    void legacyExportUsesFindAllFromFirstPage() throws Exception {
        var dao = mock(DeviceLogDAO.class, CALLS_REAL_METHODS);
        var filter = new DeviceLogFilter();
        filter.setPageNum(9);
        var record = mock(DeviceLogRecord.class);
        when(dao.findAll(filter)).thenAnswer(call -> {
            assertTrue(filter.isExport());
            return filter.getPageNum() <= 2 ? List.of(record) : List.of();
        });
        var rows = new ArrayList<DeviceLogRecord>();
        dao.export(filter, rows::add);
        assertEquals(List.of(record, record), rows);
    }

    @Test
    void legacyProvidersFailClosedForWritesRequiringNewChecks() {
        var logs = mock(DeviceLogDAO.class, CALLS_REAL_METHODS);
        var settings = mock(DeviceLogPluginSettingsDAO.class, CALLS_REAL_METHODS);
        assertAll(
                () -> assertThrows(UnsupportedOperationException.class,
                        () -> logs.insertDeviceLogRecords(3, 7, "ip", List.of())),
                () -> assertThrows(UnsupportedOperationException.class,
                        () -> settings.saveRuleAndGetTargets(mock(DeviceLogRule.class))),
                () -> assertThrows(UnsupportedOperationException.class, () -> settings.deleteRuleAndGetTargets(5)));
    }
}
