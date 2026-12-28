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

package com.hmdm.plugins.push.guice;

import com.google.inject.Injector;
import com.google.inject.Module;
import com.hmdm.guice.AbstractPluginInitializer;
import com.hmdm.guice.module.ConfigureModule;
import com.hmdm.guice.module.PersistenceModule;
import com.hmdm.notification.guice.module.NotificationEngineSelectorModule;
import com.hmdm.notification.guice.module.NotificationMqttConfigModule;
import com.hmdm.notification.guice.module.NotificationPersistenceModule;
import com.hmdm.plugin.guice.module.PluginPlatformPersistenceModule;
import com.hmdm.plugins.push.guice.module.PushLiquibaseModule;
import com.hmdm.plugins.push.guice.module.PushPersistenceModule;
import com.hmdm.plugins.push.guice.module.PushRestModule;
import com.hmdm.plugins.push.guice.module.PushScheduleTaskModule;
import com.hmdm.plugins.push.guice.module.PushTaskModule;
import jakarta.servlet.ServletContext;
import java.util.List;

public final class Initializer extends AbstractPluginInitializer {

    @Override
    protected String getPluginName() {
        return "PUSH";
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
                new PushPersistenceModule(coreContext),
                new PushLiquibaseModule(coreContext),
                new PushRestModule()
        );
    }

    @Override
    protected void initTasks(Injector injector) {
        injector.getInstance(PushTaskModule.class).init();
        injector.getInstance(PushScheduleTaskModule.class).init();
    }
}
