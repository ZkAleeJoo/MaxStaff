package org.zkaleejoo.listeners;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.zkaleejoo.MaxStaff;

public class ReportJoinListener implements Listener {

    private final MaxStaff plugin;

    public ReportJoinListener(MaxStaff plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        if (plugin.getReportManager() != null) {
            plugin.getReportManager().deliverPendingReporterNotifications(event.getPlayer());
        }
    }
}
