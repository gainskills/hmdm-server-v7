package com.hmdm.plugins.push.guice.module;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.hmdm.plugin.PluginTaskModule;
import com.hmdm.plugin.persistence.PluginDAO;
import com.hmdm.plugin.service.PluginVersionService;
import com.hmdm.plugins.push.PushPluginConfigurationImpl;
import com.hmdm.plugins.push.service.PushRetentionService;
import com.hmdm.util.BackgroundTaskRunnerService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.RejectedExecutionException;
import org.slf4j.LoggerFactory;

@Singleton
public class PushTaskModule implements PluginTaskModule {
    private final PluginDAO pluginDAO;
    private final AtomicBoolean initialized = new AtomicBoolean();
    private BackgroundTaskRunnerService runner;
    private PushRetentionService retention;

    /**
     * <p>Constructs new <code>PushTaskModule</code> instance. This implementation does nothing.</p>
     *
     * @param pluginDAO
     */
    public PushTaskModule(PluginDAO pluginDAO) {
        this.pluginDAO = pluginDAO;
    }

    @Inject
    public PushTaskModule(PluginDAO pluginDAO, BackgroundTaskRunnerService runner, PushRetentionService retention) {
        this(pluginDAO);
        this.runner = runner;
        this.retention = retention;
    }

    private String getPluginId() {
        return PushPluginConfigurationImpl.PLUGIN_ID;
    }

    @Override
    public void init() {
        if (!initialized.compareAndSet(false, true)) return;
        pluginDAO.updatePluginVersion(getPluginId(), PluginVersionService.getVersion(this.getClass(), getPluginId()));
        if (runner != null) {
            try { runner.submitFixedDelayTask(retention::runCleanup, 1, 24, TimeUnit.HOURS); }
            catch (RejectedExecutionException e) {
                LoggerFactory.getLogger(PushTaskModule.class).warn("Push retention scheduler rejected registration");
            }
        }
    }
}
