import { InjectionToken, Signal } from '@angular/core';

/** Read-only projection of the host identity. Never contains credentials or mutable user state. */
export interface PluginIdentity {
  readonly session: Signal<symbol | null>;
  readonly current: Signal<Readonly<{
    userId: number;
    customerId: number;
    unrestrictedDevices: boolean;
  }> | null>;
  hasPermission(permission: string): boolean;
  captureIdentity(): () => boolean;
}

/** No default provider: isolated remotes must fail closed for destructive operations. */
export const PLUGIN_IDENTITY = new InjectionToken<PluginIdentity>('HMDM plugin identity');
