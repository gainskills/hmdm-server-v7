package com.hmdm.rest.resource;

import com.hmdm.persistence.domain.User;
import com.hmdm.persistence.domain.UserRole;
import com.hmdm.plugins.audit.rest.AuditResource;
import com.hmdm.plugins.audit.rest.json.AuditLogFilter;
import com.hmdm.plugins.deviceinfo.rest.DeviceInfoResource;
import com.hmdm.plugins.deviceinfo.rest.json.DynamicInfoFilter;
import com.hmdm.plugins.devicelog.rest.json.DeviceLogFilter;
import com.hmdm.plugins.devicelog.rest.resource.DeviceLogResource;
import com.hmdm.plugins.messaging.rest.MessagingResource;
import com.hmdm.plugins.messaging.rest.json.MessageFilter;
import com.hmdm.plugins.push.rest.PushResource;
import com.hmdm.plugins.push.rest.json.PushMessageFilter;
import com.hmdm.plugins.push.rest.json.PushScheduleFilter;
import com.hmdm.rest.json.PaginatedData;
import com.hmdm.security.SecurityContext;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SearchPaginationTest {
    @Test void acceptsLargestPageSizeAndLastRepresentableOffset() {
        assertTrue(PaginatedData.isValidPage(1, 1000));
        assertTrue(PaginatedData.isValidPage(1_073_741_824, 2));
        assertFalse(PaginatedData.isValidPage(1_073_741_825, 2));
    }

    @Test void pluginSearchesRejectInvalidPagesBeforeReadingData() {
        var role = new UserRole();
        role.setSuperAdmin(true);
        var user = new User();
        user.setUserRole(role);
        SecurityContext.init(user);
        try {
            var audit = new AuditLogFilter();
            audit.setPageSize(1001);
            assertEquals("Invalid pagination", new AuditResource().getLogs(audit).getMessage());

            var info = new DynamicInfoFilter();
            info.setPageNum(0);
            assertEquals("Invalid pagination", new DeviceInfoResource().getPhotos(info).getMessage());

            var logs = new DeviceLogFilter();
            logs.setPageSize(-1);
            assertEquals("Invalid pagination", new DeviceLogResource().getLogs(logs).getMessage());

            var messages = new MessageFilter();
            messages.setPageNum(Integer.MAX_VALUE);
            assertEquals("Invalid pagination", new MessagingResource().getMessages(messages).getMessage());

            var history = new PushMessageFilter();
            history.setPageSize(0);
            var push = new PushResource();
            assertEquals("Invalid pagination", push.getMessages(history).getMessage());

            var schedules = new PushScheduleFilter();
            schedules.setPageNum(-1);
            assertEquals("Invalid pagination", push.getTasks(schedules).getMessage());
        } finally {
            SecurityContext.release();
        }
    }
}
