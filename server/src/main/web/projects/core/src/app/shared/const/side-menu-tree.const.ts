import { TSideMenuNode } from '../types/side-menu-node.type';

export const SIDE_MENU_TREE: TSideMenuNode[] = [
  {
    name: 'tab.dashboard',
    route: '/home/dashboard',
    icon: 'dashboard',
    opts: { exact: true },
  },
  {
    name: 'tab.devices',
    route: '/home/devices',
    icon: 'devices',
  },
  {
    name: 'tab.applications',
    route: 'applications',
    icon: 'apps',
    permission: 'applications',
  },
  {
    name: 'tab.configurations',
    route: 'configurations',
    icon: 'settings',
    permission: 'configurations',
  },
  {
    name: 'tab.files',
    route: 'files',
    icon: 'folder',
    permission: 'files',
  },
  {
    name: 'tab.alerts',
    route: 'alerts',
    icon: 'warning',
    permission: 'alerts',
  },
  {
    name: 'menu.settings',
    children: [
      {
        name: 'tab.common.settings',
        route: 'settings/devices',
        icon: 'table_chart',
        permission: 'settings',
      },
      {
        name: 'tab.users',
        route: 'settings/users',
        icon: 'people',
        permission: 'settings',
      },
      {
        name: 'tab.roles',
        route: 'settings/roles',
        icon: 'security',
        permission: 'settings',
      },
      {
        name: 'tab.groups',
        route: 'settings/groups',
        icon: 'group_work',
        permission: 'settings',
      },
      {
        name: 'tab.icons',
        route: 'settings/icons',
        icon: 'insert_photo',
        permission: 'settings',
      },
      {
        name: 'tab.language',
        route: 'settings/general',
        icon: 'settings',
        permission: 'settings',
      },
      {
        name: 'tab.plugins',
        route: 'settings/plugins',
        icon: 'extension',
        permission: 'plugins_customer_access_management',
      },
      ...((window as any).__DYNPLUGINS__ ?? [])
        .filter((plugin: any) => plugin.hasSettingsPage)
        .map((plugin: any) => ({
          name: plugin.nameLocalizationKey,
          pluginName: plugin.identifier,
          route: plugin.path + '/settings',
          icon: plugin.icon || 'extension',
          permission: plugin.settingsPermission || null,
        })),
    ],
  },
  // Hidden by the menu if there are no plugins
  {
    name: 'menu.functions',
    icon: 'functions',
    children: [
      ...((window as any).__DYNPLUGINS__ ?? []).map((plugin: any) => ({
        name: plugin.nameLocalizationKey,
        pluginName: plugin.identifier,
        route: plugin.path,
        icon: plugin.icon || 'extension',
        permission: plugin.functionsPermission || null,
        opts: { exact: true },
      })),
    ],
  },
];
