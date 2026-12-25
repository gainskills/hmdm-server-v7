import { HttpInterceptorFn } from '@angular/common/http';
import { environment } from '../../../environments/environment';

// Plugin REST calls: rest/private/plugin-<id>/...
const PLUGIN_REST_URL = /^rest\/private\/plugin-([a-z0-9]+)\//;

export const baseUrlInterceptor: HttpInterceptorFn = (req, next) => {
  if (req.url.startsWith('http://') || req.url.startsWith('https://')) {
    return next(req);
  }

  const apiReq = req.clone({
    url: `${environment.baseApiUrl}${addPluginPrefix(req.url)}`,
  });

  return next(apiReq);
};

// Plugin REST methods are available at plugins/<id>/rest/... both for plugins built as JAR (served by the core)
// and as WAR (deployed in a separate /plugins/<id> context), so the plugin calls are sent there
export function addPluginPrefix(url: string): string {
  const match = url.match(PLUGIN_REST_URL);
  if (match && isRegisteredPlugin(match[1])) {
    return `plugins/${match[1]}/${url}`;
  }
  return url;
}

function isRegisteredPlugin(identifier: string): boolean {
  const plugins: { identifier: string }[] = (window as any)['__DYNPLUGINS__'] || [];
  return plugins.some((plugin) => plugin.identifier === identifier);
}
