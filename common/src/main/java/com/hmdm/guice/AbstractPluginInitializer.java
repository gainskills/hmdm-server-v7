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

package com.hmdm.guice;

import com.google.inject.Binding;
import com.google.inject.Guice;
import com.google.inject.Injector;
import com.google.inject.Key;
import com.google.inject.Module;
import com.google.inject.Stage;
import com.google.inject.servlet.GuiceServletContextListener;
import com.hmdm.util.BackgroundTaskRunnerService;
import com.hmdm.util.StringUtil;
import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletContextEvent;
import java.util.List;

/**
 * Shared Guice servlet context listener for standalone plugin WAR deployments.
 * Retains and shuts down any {@link BackgroundTaskRunnerService} created by the plugin's injector.
 */
public abstract class AbstractPluginInitializer extends GuiceServletContextListener {
    private ServletContext context;
    private ServletContext coreContext;
    private Injector injector;
    private BackgroundTaskRunnerService taskRunner;

    protected abstract String getPluginName();

    protected abstract List<Module> getModules(ServletContext context, ServletContext coreContext);

    protected abstract void initTasks(Injector injector);

    @Override
    protected Injector getInjector() {
        String tag = "[HMDM-" + getPluginName() + "-INITIALIZER]";
        try {
            this.injector = Guice.createInjector(Stage.PRODUCTION, getModules(this.context, this.coreContext));
            System.out.println(tag + ": Application initialization was successful");
        } catch (Exception e) {
            System.err.println(tag + ": Unexpected error during injector initialization: " + e);
            e.printStackTrace();
            System.out.println(tag + ": Application initialization has failed");
        }
        return this.injector;
    }

    @Override
    public void contextInitialized(ServletContextEvent servletContextEvent) {
        this.context = servletContextEvent.getServletContext();
        String coreContextPath = StringUtil.resolveParameter(
                this.context.getInitParameter("core.context.path"), "/");
        ServletContext resolvedCore = this.context.getContext(coreContextPath);
        this.coreContext = resolvedCore != null ? resolvedCore : this.context;

        // The core application configures the shared SLF4J provider.
        super.contextInitialized(servletContextEvent);

        if (this.injector == null) {
            return;
        }
        try {
            retainTaskRunner();
            initTasks(this.injector);
            retainTaskRunner();
        } catch (RuntimeException | Error failure) {
            retainTaskRunner();
            try {
                contextDestroyed(servletContextEvent);
            } catch (RuntimeException | Error cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            throw failure;
        }
    }

    private void retainTaskRunner() {
        if (this.taskRunner != null || this.injector == null) {
            return;
        }
        Binding<BackgroundTaskRunnerService> binding =
                this.injector.getExistingBinding(Key.get(BackgroundTaskRunnerService.class));
        if (binding != null) {
            this.taskRunner = binding.getProvider().get();
        }
    }

    @Override
    public void contextDestroyed(ServletContextEvent servletContextEvent) {
        BackgroundTaskRunnerService runner = this.taskRunner;
        this.taskRunner = null;
        if (runner != null) {
            try {
                runner.shutdown();
            } catch (Exception e) {
                System.err.println("[HMDM-" + getPluginName()
                        + "-INITIALIZER]: Error shutting down background tasks: " + e);
            }
        }
        super.contextDestroyed(servletContextEvent);
    }
}
