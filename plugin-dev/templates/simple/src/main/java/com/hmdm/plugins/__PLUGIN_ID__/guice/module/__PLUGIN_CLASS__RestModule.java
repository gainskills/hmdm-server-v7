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

import com.hmdm.plugin.guice.module.AbstractPluginRestModule;
import com.hmdm.plugins.__PLUGIN_ID__.__PLUGIN_CLASS__PluginConfigurationImpl;
import com.hmdm.plugins.__PLUGIN_ID__.rest.__PLUGIN_CLASS__Resource;
// @@IF_SETTINGS@@
import com.hmdm.plugins.__PLUGIN_ID__.rest.__PLUGIN_CLASS__SettingsResource;
// @@END_SETTINGS@@

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * <p>A <code>Guice</code> module for <code>__PLUGIN_CLASS__ Plugin</code> REST resources.</p>
 */
public class __PLUGIN_CLASS__RestModule extends AbstractPluginRestModule {

    /**
     * <p>A list of patterns for URIs for plugin resources which prohibit anonymous access.</p>
     */
    @Override
    protected List<String> getProtectedResources() {
        return Arrays.asList(
                "/rest/private/plugin-__PLUGIN_ID__/*"
        );
    }

    /**
     * <p> A list of patterns for URIs for plugin resources available to devices</p>
     */
    @Override
    protected List<String> getPublicResources() {
        return Collections.emptyList();
    }

    @Override
    protected String getPluginId() {
        return __PLUGIN_CLASS__PluginConfigurationImpl.PLUGIN_ID;
    }

    /**
     * <p>Constructs new <code>__PLUGIN_CLASS__RestModule</code> instance. This implementation does nothing.</p>
     */
    public __PLUGIN_CLASS__RestModule() {
    }

    /**
     * <p>Configures the <code>__PLUGIN_CLASS__ Plugin</code> REST resources.</p>
     */
    protected void configureServlets() {
        super.configureServlets();
        this.bind(__PLUGIN_CLASS__Resource.class);
// @@IF_SETTINGS@@
        this.bind(__PLUGIN_CLASS__SettingsResource.class);
// @@END_SETTINGS@@
    }
}
