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

package com.hmdm.plugins.__PLUGIN_ID__.guice;

import com.google.inject.Injector;
import com.google.inject.Module;
import com.hmdm.guice.AbstractPluginInitializer;
import com.hmdm.guice.module.ConfigureModule;
import com.hmdm.guice.module.PersistenceModule;
import com.hmdm.plugin.guice.module.PluginPlatformPersistenceModule;
import com.hmdm.plugins.__PLUGIN_ID__.guice.module.__PLUGIN_CLASS__LiquibaseModule;
import com.hmdm.plugins.__PLUGIN_ID__.guice.module.__PLUGIN_CLASS__PersistenceModule;
import com.hmdm.plugins.__PLUGIN_ID__.guice.module.__PLUGIN_CLASS__RestModule;
import com.hmdm.plugins.__PLUGIN_ID__.guice.module.__PLUGIN_CLASS__TaskModule;
import jakarta.servlet.ServletContext;
import java.util.List;

public final class Initializer extends AbstractPluginInitializer {

    @Override
    protected String getPluginName() {
        return "__PLUGIN_ID_UPPER__";
    }

    @Override
    protected List<Module> getModules(ServletContext context, ServletContext coreContext) {
        return List.of(
                // Core modules
                new ConfigureModule(coreContext),
                new PersistenceModule(coreContext),
                new PluginPlatformPersistenceModule(coreContext),
                // Own modules
                new __PLUGIN_CLASS__PersistenceModule(coreContext),
                new __PLUGIN_CLASS__LiquibaseModule(coreContext),
                new __PLUGIN_CLASS__RestModule()
        );
    }

    @Override
    protected void initTasks(Injector injector) {
        injector.getInstance(__PLUGIN_CLASS__TaskModule.class).init();
    }
}
