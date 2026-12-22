/*
 *
 * Headwind MDM: Open Source Android MDM Software
 * https://h-mdm.com
 *
 * Copyright (C) 2019 Headwind Solutions LLC (https://h-mdm.com)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *       http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 */

package com.hmdm.plugins.__PLUGIN_ID__.guice.module;

import com.google.inject.Inject;
import com.hmdm.plugin.PluginTaskModule;
import com.hmdm.plugin.persistence.PluginDAO;
import com.hmdm.plugin.service.PluginVersionService;
import com.hmdm.plugins.__PLUGIN_ID__.__PLUGIN_CLASS__PluginConfigurationImpl;

/**
 * <p>A module used for initializing the tasks to be executed in background.</p>
 */
public class __PLUGIN_CLASS__TaskModule implements PluginTaskModule {

    /**
     * <p>An interface to plugin persistence layer.</p>
     */
    private final PluginDAO pluginDAO;

    /**
     * <p>Constructs new <code>__PLUGIN_CLASS__TaskModule</code> instance. This implementation does nothing.</p>
     */
    @Inject
    public __PLUGIN_CLASS__TaskModule(PluginDAO pluginDAO) {
        this.pluginDAO = pluginDAO;
    }

    /**
     * <p>Initializes this module. Updates the plugin version in DB.</p>
     *
     * <p>Schedule the plugin background tasks and register the event listeners here.</p>
     */
    @Override
    public void init() {
        String pluginId = __PLUGIN_CLASS__PluginConfigurationImpl.PLUGIN_ID;
        pluginDAO.updatePluginVersion(pluginId, PluginVersionService.getVersion(this.getClass(), pluginId));
    }

}
