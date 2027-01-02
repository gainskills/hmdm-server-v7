import { computed, inject, Provider } from '@angular/core';
import { PLUGIN_IDENTITY, PluginIdentity } from 'hmdm-ui-kit';
import { AuthService } from './services/auth.service';
import { UserStateService } from './services/user-state.service';

export const pluginIdentityProvider: Provider = {
  provide: PLUGIN_IDENTITY,
  useFactory: (): PluginIdentity => {
    const users = inject(UserStateService);
    const auth = inject(AuthService);
    return {
      session: users.session,
      current: computed(() => {
        const user = users.currentUser();
        return user ? { userId: user.id, customerId: user.customerId,
          unrestrictedDevices: Boolean(user.superAdmin || user.userRole?.superAdmin || user.allDevicesAvailable) } : null;
      }),
      hasPermission: (permission) => {
        const user = users.currentUser();
        return !!user && (user.superAdmin || !!user.userRole?.superAdmin
          || !!user.userRole?.permissions?.some((p) => p.name === permission));
      },
      captureIdentity: () => {
        const session = users.session();
        const ownsGeneration = auth.captureIdentity();
        return () => session !== null && session === users.session() && ownsGeneration();
      },
    };
  },
};
