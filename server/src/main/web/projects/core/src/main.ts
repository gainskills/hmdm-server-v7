import { initFederation } from '@angular-architects/native-federation';
import type { Routes } from '@angular/router';
import type { THttpResponse } from 'hmdm-ui-kit';
import { environment } from './environments/environment';

export type TServerPlugin = {
  id: number;
  identifier: string;
  name: string;
  description: string;
  createTime: string;
  disabled: boolean;
  nameLocalizationKey: string;
  settingsPermission: string;
  functionsPermission: string;
  deviceFunctionsPermission: string;
  enabledForDevice: boolean;
  baseUrl: string;
  baseUrlDev: string;
  icon: string;
};

// The panel's path on the server: '' at the server root, e.g. '/hmdm' under a context path.
// Plugins served by the panel itself are registered as /plugins/<id> and need this in front.
const basePath = new URL(document.baseURI).pathname.replace(/\/$/, '');

async function start() {
  let plugins: TServerPlugin[] = [];
  try {
    const response = await fetch(`${environment.baseApiUrl}rest/public/plugin/main/registered`);
    if (!response.ok) throw new Error(`Plugin discovery failed (HTTP ${response.status})`);
    const manifest: THttpResponse<TServerPlugin[]> = await response.json();
    if (Array.isArray(manifest.data)) plugins = manifest.data;
  } catch (error) {
    console.error('Plugin discovery failed', error);
  }

  const candidates = plugins
    .filter((plugin) => !plugin.disabled)
    .map((plugin) => ({
      ...plugin,
      path: `plugins/${plugin.identifier}`,
      baseUrl: environment.development
        ? plugin.baseUrlDev
        : plugin.baseUrl?.startsWith('/plugins/')
          ? basePath + plugin.baseUrl
          : plugin.baseUrl,
    }))
    .filter((plugin) => plugin.baseUrl);

  const manifest = Object.fromEntries(
    candidates.map(({ identifier, baseUrl }) => [identifier, `${baseUrl}/remoteEntry.json`]),
  );
  const { adapters, loadRemoteModule } = await initFederation(manifest).catch((error) => {
    console.error('Plugin initialization failed', error);
    return initFederation({});
  });

  (window as any).__DYNPLUGINS__ = candidates
    .filter(({ identifier }) => adapters.remoteInfoRepo.contains(identifier))
    .map((plugin) => ({
      ...plugin,
      loadRoutes: () =>
        loadRemoteModule<{ MFE_ROUTES: Routes }>(plugin.identifier, './routes').then((m) => m.MFE_ROUTES),
    }));

  await import('./bootstrap');
}

start().catch((error) => console.error('Bootstrap failed', error));
