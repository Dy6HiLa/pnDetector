package ru.privatenull.pndetector.core;

import org.bukkit.plugin.java.JavaPlugin;
import org.pnfolder.pnlibrary.api.plugin.PluginRegistration;
import org.pnfolder.pnlibrary.api.runtime.PnLibraryProvider;

/** Регистрация в pnLibrary. Класс загружается только когда библиотека уже работает. */
public final class Updates {
    private Updates() {}

    public static AutoCloseable register(JavaPlugin plugin) {
        PluginRegistration registration = PnLibraryProvider.get().getPlugins().register(plugin);
        try {
            registration.registerModule("pndetector", builder -> builder
                    .metrics(metrics -> metrics.bStats(36280))
                    .updates("Dy6HiLa", "pnDetector", updater -> updater
                            .supportedApi(3, 3)
                            .configurationBackup(plugin.getDataFolder().toPath(), "config.yml")));
        } catch (RuntimeException | LinkageError ex) {
            registration.close();
            throw ex;
        }
        return () -> {
            if (!registration.isClosed()) registration.close();
        };
    }
}
