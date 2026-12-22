package com.hmdm.rest.resource;

import com.hmdm.persistence.domain.User;
import com.hmdm.persistence.domain.UserRole;
import com.hmdm.rest.json.UpdateRequest;
import com.hmdm.security.SecurityContext;
import com.hmdm.util.StatsSender;
import com.hmdm.util.UpdateSettings;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.mockito.Mockito.*;

class UpdateStatsTest {
    @ParameterizedTest
    @CsvSource({"true,true,1", "true,false,0", "false,true,0", "false,false,0"})
    void requiresServerPermissionAndRequestConsent(boolean enabled, boolean consent, int calls) {
        User user = new User();
        UserRole role = new UserRole();
        role.setSuperAdmin(true);
        user.setUserRole(role);
        StatsSender sender = mock(StatsSender.class);
        UpdateResource resource = new UpdateResource(".", "https://example.org", enabled, null, null, sender, null);
        UpdateRequest request = new UpdateRequest();
        request.setUpdates(List.of());
        request.setSendStats(consent);
        SecurityContext.init(user);
        try {
            resource.downloadUpdates(request);
            verify(sender, times(calls)).sendStats(UpdateSettings.STAT_URL, "https", "example.org", "");
            verifyNoMoreInteractions(sender);
        } finally {
            SecurityContext.release();
        }
    }
}
