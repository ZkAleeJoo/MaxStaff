package org.zkaleejoo.commands;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.zkaleejoo.MaxStaff;
import org.zkaleejoo.config.MainConfigManager;
import org.zkaleejoo.managers.ReportFilter;
import org.zkaleejoo.managers.ReportRecord;
import org.zkaleejoo.utils.FoliaCompat;
import org.zkaleejoo.utils.MessageUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

public class ReportsCommand implements CommandExecutor, TabCompleter {

    private static final List<String> SUBCOMMANDS = List.of("open", "claimed", "mine", "closed", "all", "view");

    private final MaxStaff plugin;

    public ReportsCommand(MaxStaff plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        MainConfigManager cfg = plugin.getMainConfigManager();
        Player staff = CommandContextUtil.requirePlayer(sender, cfg);
        if (staff == null) {
            return true;
        }

        if (!cfg.isReportEnabled()) {
            staff.sendMessage(MessageUtils.getColoredMessage(cfg.getPrefix() + cfg.getReportDisabled()));
            return true;
        }

        if (!CommandContextUtil.requirePermission(staff, "maxstaff.reports.view", cfg)) {
            return true;
        }

        if (!cfg.isReportStorageEnabled()) {
            staff.sendMessage(MessageUtils.getColoredMessage(cfg.getPrefix() + cfg.getReportsStorageDisabled()));
            return true;
        }

        if (args.length == 0) {
            plugin.getGuiManager().openReportsMenu(staff, ReportFilter.OPEN, 0, null);
            return true;
        }

        String arg0 = args[0].toLowerCase(Locale.ROOT);
        switch (arg0) {
            case "open", "pending" -> {
                plugin.getGuiManager().openReportsMenu(staff, ReportFilter.OPEN, 0, null);
                return true;
            }
            case "claimed", "review" -> {
                plugin.getGuiManager().openReportsMenu(staff, ReportFilter.CLAIMED, 0, null);
                return true;
            }
            case "mine", "my" -> {
                plugin.getGuiManager().openReportsMenu(staff, ReportFilter.MINE, 0, null);
                return true;
            }
            case "closed", "resolved" -> {
                plugin.getGuiManager().openReportsMenu(staff, ReportFilter.CLOSED, 0, null);
                return true;
            }
            case "all" -> {
                plugin.getGuiManager().openReportsMenu(staff, ReportFilter.ALL, 0, null);
                return true;
            }
            case "view", "open-id" -> {
                if (args.length < 2) {
                    staff.sendMessage(MessageUtils.getColoredMessage(cfg.getPrefix() + cfg.getReportsUsage()));
                    return true;
                }
                openReportByToken(staff, args[1], cfg);
                return true;
            }
            default -> {
                if (arg0.startsWith("#")) {
                    openReportByToken(staff, args[0], cfg);
                    return true;
                }
                plugin.getGuiManager().openReportsMenu(staff, ReportFilter.ALL, 0, args[0]);
                return true;
            }
        }
    }

    private void openReportByToken(Player staff, String rawToken, MainConfigManager cfg) {
        String cleaned = rawToken.startsWith("#") ? rawToken.substring(1).trim() : rawToken.trim();
        if (cleaned.isEmpty()) {
            staff.sendMessage(MessageUtils.getColoredMessage(cfg.getPrefix() + cfg.getReportsInvalidId()));
            return;
        }

        CompletableFuture<Optional<ReportRecord>> lookup;
        if (cleaned.chars().allMatch(Character::isDigit)) {
            long sequence;
            try {
                sequence = Long.parseLong(cleaned);
            } catch (NumberFormatException ignored) {
                staff.sendMessage(MessageUtils.getColoredMessage(cfg.getPrefix() + cfg.getReportsInvalidId()));
                return;
            }
            lookup = plugin.getReportManager().findBySequenceAsync(sequence);
        } else {
            lookup = plugin.getReportManager().findByIdAsync(cleaned);
        }

        lookup.whenComplete((result, error) -> {
            if (error != null) {
                plugin.getLogger().warning("Could not open report '" + rawToken + "': " + error.getMessage());
                return;
            }
            FoliaCompat.runForEntity(plugin, staff, () -> {
                if (!staff.isOnline()) {
                    return;
                }
                if (result == null || result.isEmpty()) {
                    staff.sendMessage(MessageUtils.getColoredMessage(cfg.getPrefix() + cfg.getReportsNotFound()));
                    return;
                }
                ReportRecord record = result.get();
                ReportFilter defaultFilter = switch (record.status()) {
                    case OPEN -> ReportFilter.OPEN;
                    case CLAIMED -> ReportFilter.CLAIMED;
                    case RESOLVED, REJECTED -> ReportFilter.CLOSED;
                };
                plugin.getGuiManager().openReportDetailMenu(staff, record.id(), defaultFilter, 0, null);
            });
        });
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!CommandContextUtil.hasPermissionOrAdmin(sender, "maxstaff.reports.view")) {
            return List.of();
        }
        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            List<String> suggestions = new ArrayList<>();
            for (String sub : SUBCOMMANDS) {
                if (sub.startsWith(prefix)) {
                    suggestions.add(sub);
                }
            }
            for (String playerName : CommandContextUtil.filterOnlinePlayerNamesByPrefix(args[0])) {
                if (!suggestions.contains(playerName)) {
                    suggestions.add(playerName);
                }
            }
            return suggestions;
        }
        return List.of();
    }
}
