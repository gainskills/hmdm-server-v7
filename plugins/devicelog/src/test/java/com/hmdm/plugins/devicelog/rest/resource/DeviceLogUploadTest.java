package com.hmdm.plugins.devicelog.rest.resource;

import com.google.inject.AbstractModule;
import com.google.inject.Guice;
import com.hmdm.guice.module.ConfigureModule;
import com.hmdm.persistence.UnsecureDAO;
import com.hmdm.persistence.domain.Device;
import com.hmdm.plugin.service.PluginStatusCache;
import com.hmdm.plugins.devicelog.persistence.DeviceLogDAO;
import com.hmdm.plugins.devicelog.model.DeviceLogRecord;
import com.hmdm.plugins.devicelog.rest.json.AppliedDeviceLogRule;
import com.hmdm.plugins.devicelog.rest.json.DeviceLogFilter;
import com.hmdm.rest.json.Response;
import com.hmdm.rest.json.Response.ResponseStatus;
import com.hmdm.plugins.devicelog.rest.json.UploadedDeviceLogRecord;
import com.hmdm.util.BackgroundTaskRunnerService;
import com.hmdm.util.CryptoUtil;
import jakarta.servlet.ServletContext;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

class DeviceLogUploadTest {
    @Test
    void legacyProviderCannotAcknowledgeAnUploadItCannotStoreSafely() {
        var logs = new DeviceLogDAO() {
            public List<DeviceLogRecord> findAll(DeviceLogFilter filter) { return List.of(); }
            public long countAll(DeviceLogFilter filter) { return 0; }
            public List<AppliedDeviceLogRule> getDeviceLogRules(String number) { return List.of(); }
            public int insertDeviceLogRecords(String number, String ip, List<UploadedDeviceLogRecord> batch) {
                throw new AssertionError("Cannot safely resolve a reassigned number");
            }
        };
        var devices = mock(UnsecureDAO.class);
        var tasks = mock(BackgroundTaskRunnerService.class);
        var resource = new DeviceLogPublicResource(logs, mock(PluginStatusCache.class), devices, tasks);
        var device = new Device();
        device.setId(5);
        device.setCustomerId(7);
        when(devices.getDeviceByNumber("phone")).thenReturn(device);
        assertEquals(ResponseStatus.ERROR, resource.uploadLogs("phone", List.of(new UploadedDeviceLogRecord()),
                mock(HttpServletRequest.class)).getStatus());
        verifyNoInteractions(tasks);
    }

    @Test
    void queuedUploadKeepsOriginalIdentityAfterNumberReassignment() {
        var logs = mock(DeviceLogDAO.class);
        when(logs.supportsIdentityBoundUploads()).thenReturn(true);
        var devices = mock(UnsecureDAO.class);
        var tasks = mock(BackgroundTaskRunnerService.class);
        var resource = new DeviceLogPublicResource(logs, mock(PluginStatusCache.class), devices, tasks);
        var device = new Device();
        device.setId(5);
        device.setCustomerId(7);
        when(devices.getDeviceByNumber("phone")).thenReturn(device);
        var batch = List.of(new UploadedDeviceLogRecord());
        resource.uploadLogs("phone", batch, mock(HttpServletRequest.class));
        var job = ArgumentCaptor.forClass(Runnable.class);
        verify(tasks).submitTask(job.capture());
        device.setId(9);
        device.setCustomerId(11);
        job.getValue().run();
        verify(logs).insertDeviceLogRecords("phone", 5, 7, null, batch);
        verify(devices, times(1)).getDeviceByNumber("phone");
    }

    @Test
    void uploadRejectsInvalidSignatureBeforeDeviceLookupWhenSecureEnrollmentEnabled() {
        var logs = mock(DeviceLogDAO.class);
        when(logs.supportsIdentityBoundUploads()).thenReturn(true);
        var devices = mock(UnsecureDAO.class);
        var tasks = mock(BackgroundTaskRunnerService.class);
        var resource = new DeviceLogPublicResource(logs, mock(PluginStatusCache.class), devices, tasks, true, "secret-1");

        var reqWrong = mock(HttpServletRequest.class);
        when(reqWrong.getHeader("X-Request-Signature")).thenReturn("BAD_SIG");
        Response wrongResp = resource.uploadLogs("DEV+1 2", List.of(new UploadedDeviceLogRecord()), reqWrong);
        assertEquals(ResponseStatus.ERROR, wrongResp.getStatus());
        assertEquals("error.permission.denied", wrongResp.getMessage());

        var reqEmpty = mock(HttpServletRequest.class);
        when(reqEmpty.getHeader("X-Request-Signature")).thenReturn("");
        Response emptyResp = resource.uploadLogsLegacy("DEV+1 2", List.of(new UploadedDeviceLogRecord()), reqEmpty);
        assertEquals(ResponseStatus.ERROR, emptyResp.getStatus());
        assertEquals("error.permission.denied", emptyResp.getMessage());

        verifyNoInteractions(devices, tasks);
    }

    @Test
    void uploadAcceptsValidOrMissingSignatureInStagedCompatibilityMode() {
        var logs = mock(DeviceLogDAO.class);
        when(logs.supportsIdentityBoundUploads()).thenReturn(true);
        var devices = mock(UnsecureDAO.class);
        var tasks = mock(BackgroundTaskRunnerService.class);
        var resource = new DeviceLogPublicResource(logs, mock(PluginStatusCache.class), devices, tasks, true, "secret-1");
        var device = new Device();
        device.setId(5);
        device.setCustomerId(7);
        when(devices.getDeviceByNumber("DEV+1 2")).thenReturn(device);

        var reqValid = mock(HttpServletRequest.class);
        when(reqValid.getHeader("X-Request-Signature")).thenReturn(CryptoUtil.getSHA1String("secret-1DEV+1 2"));
        assertEquals(ResponseStatus.OK, resource.uploadLogs("DEV+1 2", List.of(new UploadedDeviceLogRecord()), reqValid).getStatus());

        var reqMissing = mock(HttpServletRequest.class);
        when(reqMissing.getHeader("X-Request-Signature")).thenReturn(null);
        assertEquals(ResponseStatus.OK, resource.uploadLogsLegacy("DEV+1 2", List.of(new UploadedDeviceLogRecord()), reqMissing).getStatus());

        verify(tasks, times(2)).submitTask(any());
    }

    @Test
    void rulesRejectInvalidSignatureAndAcceptValidOrMissingSignatureInStagedMode() {
        var logs = mock(DeviceLogDAO.class);
        var rules = List.of(new AppliedDeviceLogRule());
        when(logs.getDeviceLogRules("DEV+1 2")).thenReturn(rules);
        var devices = mock(UnsecureDAO.class);
        var device = new Device();
        device.setId(5);
        device.setCustomerId(7);
        when(devices.getDeviceByNumber("DEV+1 2")).thenReturn(device);
        var resource = new DeviceLogPublicResource(logs, mock(PluginStatusCache.class), devices, mock(BackgroundTaskRunnerService.class), true, "secret-1");

        var reqWrong = mock(HttpServletRequest.class);
        when(reqWrong.getHeader("X-Request-Signature")).thenReturn("BAD_SIG");
        Response wrongResp = resource.getDeviceLogRules("DEV+1 2", reqWrong);
        assertEquals(ResponseStatus.ERROR, wrongResp.getStatus());
        assertEquals("error.permission.denied", wrongResp.getMessage());

        Response wrongLegacyResp = resource.getDeviceLogRulesLegacy("DEV+1 2", reqWrong);
        assertEquals(ResponseStatus.ERROR, wrongLegacyResp.getStatus());
        assertEquals("error.permission.denied", wrongLegacyResp.getMessage());
        verifyNoInteractions(devices);

        var reqValid = mock(HttpServletRequest.class);
        when(reqValid.getHeader("X-Request-Signature")).thenReturn(CryptoUtil.getSHA1String("secret-1DEV+1 2"));
        Response validResp = resource.getDeviceLogRules("DEV+1 2", reqValid);
        assertEquals(ResponseStatus.OK, validResp.getStatus());
        assertEquals(rules, validResp.getData());

        var reqMissing = mock(HttpServletRequest.class);
        when(reqMissing.getHeader("X-Request-Signature")).thenReturn(null);
        Response missingResp = resource.getDeviceLogRulesLegacy("DEV+1 2", reqMissing);
        assertEquals(ResponseStatus.OK, missingResp.getStatus());
        assertEquals(rules, missingResp.getData());
    }

    @Test
    void invalidSignatureIsIgnoredWhenSecureEnrollmentDisabled() {
        var logs = mock(DeviceLogDAO.class);
        when(logs.getDeviceLogRules("phone")).thenReturn(List.of());
        var devices = mock(UnsecureDAO.class);
        var device = new Device();
        device.setId(5);
        device.setCustomerId(7);
        when(devices.getDeviceByNumber("phone")).thenReturn(device);
        var resource = new DeviceLogPublicResource(logs, mock(PluginStatusCache.class), devices, mock(BackgroundTaskRunnerService.class), false, "secret-1");

        var reqWrong = mock(HttpServletRequest.class);
        when(reqWrong.getHeader("X-Request-Signature")).thenReturn("BAD_SIG");
        assertEquals(ResponseStatus.OK, resource.getDeviceLogRules("phone", reqWrong).getStatus());
    }

    @Test
    void guiceConfigureModuleWiresSecureEnrollmentAndSecretAndHandlesEdgeSignatures() {
        var servletContext = mock(ServletContext.class);
        when(servletContext.getInitParameter("secure.enrollment")).thenReturn("1");
        when(servletContext.getInitParameter("hash.secret")).thenReturn("guice-secret");
        var logs = mock(DeviceLogDAO.class);
        when(logs.getDeviceLogRules("phone")).thenReturn(List.of());
        var devices = mock(UnsecureDAO.class);
        var device = new Device();
        device.setId(5);
        device.setCustomerId(7);
        when(devices.getDeviceByNumber("phone")).thenReturn(device);
        var tasks = mock(BackgroundTaskRunnerService.class);
        var statusCache = mock(PluginStatusCache.class);

        var injector = Guice.createInjector(
                new ConfigureModule(servletContext),
                new AbstractModule() {
                    @Override
                    protected void configure() {
                        bind(DeviceLogDAO.class).toInstance(logs);
                        bind(PluginStatusCache.class).toInstance(statusCache);
                        bind(UnsecureDAO.class).toInstance(devices);
                        bind(BackgroundTaskRunnerService.class).toInstance(tasks);
                    }
                });
        var resource = injector.getInstance(DeviceLogPublicResource.class);

        var reqSpaces = mock(HttpServletRequest.class);
        when(reqSpaces.getHeader("X-Request-Signature")).thenReturn("   ");
        assertEquals("error.permission.denied", resource.getDeviceLogRules("phone", reqSpaces).getMessage());

        var reqEmpty = mock(HttpServletRequest.class);
        when(reqEmpty.getHeader("X-Request-Signature")).thenReturn("");
        assertEquals("error.permission.denied", resource.getDeviceLogRules("phone", reqEmpty).getMessage());

        var reqLowercaseValid = mock(HttpServletRequest.class);
        when(reqLowercaseValid.getHeader("X-Request-Signature"))
                .thenReturn(CryptoUtil.getSHA1String("guice-secretphone").toLowerCase(Locale.ROOT));
        assertEquals(ResponseStatus.OK, resource.getDeviceLogRules("phone", reqLowercaseValid).getStatus());
    }
}
