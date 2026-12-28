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

package com.hmdm.plugins.deviceinfo.guice;

import com.google.inject.Injector;
import com.google.inject.Module;
import com.hmdm.guice.AbstractPluginInitializer;
import com.hmdm.guice.module.ConfigureModule;
import com.hmdm.guice.module.PersistenceModule;
import com.hmdm.notification.guice.module.NotificationEngineSelectorModule;
import com.hmdm.notification.guice.module.NotificationMqttConfigModule;
import com.hmdm.notification.guice.module.NotificationPersistenceModule;
import com.hmdm.plugin.guice.module.PluginPlatformPersistenceModule;
import com.hmdm.plugins.deviceinfo.guice.module.DeviceInfoLiquibaseModule;
import com.hmdm.plugins.deviceinfo.guice.module.DeviceInfoPersistenceModule;
import com.hmdm.plugins.deviceinfo.guice.module.DeviceInfoRestModule;
import com.hmdm.plugins.deviceinfo.guice.module.DeviceInfoTaskModule;
import jakarta.servlet.ServletContext;
import java.util.List;

public final class Initializer extends AbstractPluginInitializer {

    @Override
    protected String getPluginName() {
        return "DEVICEINFO";
    }

    @Override
    protected List<Module> getModules(ServletContext context, ServletContext coreContext) {
        return List.of(
                // Core modules
                new ConfigureModule(coreContext),
                new PersistenceModule(coreContext),
                new PluginPlatformPersistenceModule(coreContext),
                // Notification modules
                new NotificationPersistenceModule(coreContext),
                new NotificationEngineSelectorModule(context),
                new NotificationMqttConfigModule(coreContext),
                // Own modules
                new DeviceInfoPersistenceModule(coreContext),
                new DeviceInfoLiquibaseModule(coreContext),
                new DeviceInfoRestModule()
        );
    }

    @Override
    protected void initTasks(Injector injector) {
        injector.getInstance(DeviceInfoTaskModule.class).init();
    }
}
