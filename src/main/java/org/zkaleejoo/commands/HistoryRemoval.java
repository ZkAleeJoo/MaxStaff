package org.zkaleejoo.commands;

import org.bukkit.command.CommandSender;
import org.zkaleejoo.MaxStaff;
import org.zkaleejoo.config.MainConfigManager;
import org.zkaleejoo.utils.FoliaCompat;

import java.util.Locale;
import java.util.Set;
import java.util.logging.Level;
import java.util.regex.Pattern;

final class HistoryRemoval {
    private static final Pattern PLAYER_NAME = Pattern.compile("[a-zA-Z0-9_]{1,16}");
    private static final Set<String> TYPES = Set.of("WARN", "MUTE", "BAN", "KICK", "BAN-IP");

    private HistoryRemoval() {
    }

    static void unwarn(MaxStaff plugin, CommandSender sender, String[] args) {
        MainConfigManager config = plugin.getMainConfigManager();
        if (args.length < 1 || args.length > 2 || !PLAYER_NAME.matcher(args[0]).matches()) {
            send(sender, config, config.getUnwarnUsage());
            return;
        }
        remove(plugin, sender, args[0], "WARN", args.length == 2 ? args[1] : "1", true);
    }

    static void take(MaxStaff plugin, CommandSender sender, String[] args) {
        MainConfigManager config = plugin.getMainConfigManager();
        if (args.length < 3 || args.length > 4 || !PLAYER_NAME.matcher(args[1]).matches()
                || !TYPES.contains(args[2].toUpperCase(Locale.ROOT))) {
            send(sender, config, config.getUseStaffTake());
            return;
        }
        remove(plugin, sender, args[1], args[2].toUpperCase(Locale.ROOT), args.length == 4 ? args[3] : "1", false);
    }

    static int parseAmount(String value) {
        try {
            int amount = Integer.parseInt(value);
            return amount > 0 ? amount : 0;
        } catch (NumberFormatException invalid) {
            return 0;
        }
    }

    private static void remove(MaxStaff plugin, CommandSender sender, String target, String type, String input,
            boolean unwarn) {
        MainConfigManager config = plugin.getMainConfigManager();
        int amount = parseAmount(input);
        if (amount == 0) {
            send(sender, config, config.getTakeNumberInvalid());
            return;
        }

        String actor = sender.getName();
        plugin.getPunishmentManager().takeHistory(target, type, amount).whenComplete((removed, error) -> {
            if (error != null) {
                plugin.getLogger().log(Level.SEVERE, "Could not remove " + type + " history for " + target, error);
            } else if (removed > 0) {
                plugin.getLogger().info(actor + " -> " + (unwarn ? "UNWARN" : "TAKE " + type)
                        + " -> " + target + " (" + removed + ")");
            }
            FoliaCompat.runForSender(plugin, sender, () -> {
                String message;
                if (error != null) {
                    message = config.getHistoryWriteError();
                } else if (removed == 0) {
                    message = unwarn ? config.getNoWarnings() : config.getPlayerNoHistory();
                } else {
                    message = (unwarn ? config.getUnwarnSuccess() : config.getMsgTakeSuccess())
                            .replace("{amount}", String.valueOf(removed)).replace("{type}", type);
                }
                send(sender, config, message.replace("{target}", target));
            });
        });
    }

    private static void send(CommandSender sender, MainConfigManager config, String message) {
        CommandContextUtil.sendPrefixed(sender, config.getPrefix() + message);
    }
}
