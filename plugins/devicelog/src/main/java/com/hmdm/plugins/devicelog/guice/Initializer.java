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

package com.hmdm.plugins.devicelog.guice;

import com.google.inject.Injector;
import com.google.inject.Module;
import com.hmdm.guice.AbstractPluginInitializer;
import com.hmdm.guice.module.ConfigureModule;
import com.hmdm.guice.module.PersistenceModule;
import com.hmdm.notification.guice.module.NotificationEngineSelectorModule;
import com.hmdm.notification.guice.module.NotificationMqttConfigModule;
import com.hmdm.notification.guice.module.NotificationPersistenceModule;
import com.hmdm.plugin.PluginTaskModule;
import com.hmdm.plugin.guice.module.PluginPlatformPersistenceModule;
import com.hmdm.plugins.devicelog.guice.module.DeviceLogLiquibaseModule;
import com.hmdm.plugins.devicelog.guice.module.DeviceLogRestModule;
import com.hmdm.plugins.devicelog.guice.module.DeviceLogTaskModule;
import com.hmdm.plugins.devicelog.persistence.DeviceLogPersistenceConfiguration;
import com.hmdm.plugins.devicelog.persistence.postgres.DeviceLogPostgresPersistenceConfiguration;
import jakarta.servlet.ServletContext;
import java.util.ArrayList;
import java.util.List;

public final class Initializer extends AbstractPluginInitializer {

    private DeviceLogPersistenceConfiguration persistenceConfig;
    private ServletContext resolvedCoreContext;

    @Override
    protected String getPluginName() {
        return "DEVICELOG";
    }

    private DeviceLogPersistenceConfiguration resolvePersistenceConfig(ServletContext coreContext) {
        if (persistenceConfig == null) {
            final String configClass = com.hmdm.util.StringUtil.resolveParameter(
                    coreContext.getInitParameter("plugin.devicelog.persistence.config.class"), "");
            if (!configClass.isEmpty()) {
                try {
                    persistenceConfig = (DeviceLogPersistenceConfiguration) Class.forName(configClass)
                            .getDeclaredConstructor().newInstance();
                } catch (ReflectiveOperationException e) {
                    throw new IllegalArgumentException("Could not initialize persistence layer for Device Log plugin", e);
                }
            } else {
                persistenceConfig = new DeviceLogPostgresPersistenceConfiguration();
            }
        }
        return persistenceConfig;
    }

    @Override
    protected List<Module> getModules(ServletContext context, ServletContext coreContext) {
        this.resolvedCoreContext = coreContext;
        List<Module> modules = new ArrayList<>(List.of(
                // Core modules
                new ConfigureModule(coreContext),
                new PersistenceModule(coreContext),
                new PluginPlatformPersistenceModule(coreContext),
                // Notification modules
                new NotificationPersistenceModule(coreContext),
                new NotificationEngineSelectorModule(context),
                new NotificationMqttConfigModule(coreContext),
                // Own modules
                new DeviceLogLiquibaseModule(coreContext)
        ));
        modules.addAll(resolvePersistenceConfig(coreContext).getPersistenceModules(coreContext));
        modules.add(new DeviceLogRestModule());
        return modules;
    }

    @Override
    protected void initTasks(Injector injector) {
        injector.getInstance(DeviceLogTaskModule.class).init();
        if (persistenceConfig != null) {
            persistenceConfig.getTaskModules(this.resolvedCoreContext).ifPresent(taskClasses -> {
                for (Class<? extends PluginTaskModule> taskClass : taskClasses) {
                    injector.getInstance(taskClass).init();
                }
            });
        }
    }
}
