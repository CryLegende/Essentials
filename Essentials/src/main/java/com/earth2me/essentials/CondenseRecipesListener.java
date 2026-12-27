package com.earth2me.essentials;

import com.earth2me.essentials.commands.Commandcondense;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.event.server.PluginEnableEvent;
import org.bukkit.event.server.ServerLoadEvent;

/**
 * Keeps the recipes of /condense up to date: they are read once the server has started, and again when a plugin or a data
 * pack may have changed them.
 */
final class CondenseRecipesListener implements Listener {
    private final Essentials ess;

    CondenseRecipesListener(final Essentials ess) {
        this.ess = ess;
    }

    @EventHandler
    public void onServerLoad(final ServerLoadEvent event) {
        refresh();
    }

    @EventHandler
    public void onPluginEnable(final PluginEnableEvent event) {
        refresh();
    }

    @EventHandler
    public void onPluginDisable(final PluginDisableEvent event) {
        refresh();
    }

    private void refresh() {
        Commandcondense.forgetRecipes();
        if (ess.isEnabled()) {
            // A few seconds later, recipes some plugins add after their start are there too
            ess.scheduleSyncDelayedTask(() -> Commandcondense.loadRecipes(ess.getServer()), 100L);
        }
    }
}
