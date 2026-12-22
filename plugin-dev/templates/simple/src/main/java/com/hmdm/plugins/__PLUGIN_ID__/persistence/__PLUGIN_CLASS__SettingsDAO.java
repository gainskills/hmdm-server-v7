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

package com.hmdm.plugins.__PLUGIN_ID__.persistence;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.hmdm.plugins.__PLUGIN_ID__.persistence.domain.__PLUGIN_CLASS__Settings;

/**
 * <p>A DAO for {@link __PLUGIN_CLASS__Settings} domain objects.</p>
 *
 * <p>This is a stub. To store the plugin settings, create a table 'plugin___PLUGIN_ID___settings', a MyBatis mapper
 * (com.hmdm.plugins.__PLUGIN_ID__.persistence.mapper) and use it here.</p>
 */
@Singleton
public class __PLUGIN_CLASS__SettingsDAO {

    /**
     * <p>Constructs new <code>__PLUGIN_CLASS__SettingsDAO</code> instance. This implementation does nothing.</p>
     */
    @Inject
    public __PLUGIN_CLASS__SettingsDAO() {
    }

    /**
     * <p>Gets the plugin settings for the customer account associated with the current user.</p>
     *
     * @return plugin settings for current customer account or <code>null</code> if there are no such settings found.
     */
    public __PLUGIN_CLASS__Settings getPluginSettings() {
        return null;
    }

    /**
     * <p>Saves the specified plugin settings applying the current security context.</p>
     *
     * @param settings plugin settings to be saved.
     */
    public void savePluginSettings(__PLUGIN_CLASS__Settings settings) {
    }
}
