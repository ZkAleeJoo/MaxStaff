package org.zkaleejoo.managers;

import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.zkaleejoo.MaxStaff;
import org.zkaleejoo.config.MainConfigManager;
import org.zkaleejoo.utils.FoliaCompat;
import org.zkaleejoo.utils.FoliaCompat.WrappedTask;
import org.zkaleejoo.utils.MessageUtils;

import java.nio.file.Path;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

public class ReportManager {

    private static final long MYSQL_COUNTS_REFRESH_TICKS = 20L * 15L;
    private static final long CLEANUP_INTERVAL_TICKS = 20L * 60L * 60L * 6L;
    private static final long JOIN_NOTIFICATION_DELAY_TICKS = 40L;

    public record ReportRecordMeta(String id, long sequentialIndex, long createdAtEpochMillis, String timestamp) {
    }

    private final MaxStaff plugin;
    private final ReportStorage storage;
    private final boolean usingMysql;
    private final Map<UUID, Long> cooldowns = new ConcurrentHashMap<>();
    private final AtomicLong transientSequence = new AtomicLong(1L);
    private final AtomicReference<ReportStorage.ReportCounts> cachedCounts = new AtomicReference<>(
            ReportStorage.ReportCounts.EMPTY);
    private final WrappedTask cooldownCleanupTask;
    private final WrappedTask closedCleanupTask;
    private final WrappedTask countsRefreshTask;

    public ReportManager(MaxStaff plugin) {
        this.plugin = plugin;
        if (plugin.getPunishmentManager() instanceof PunishmentManagerMysql mysqlManager) {
            this.storage = new MysqlReportStorage(mysqlManager::getSqlConnection, plugin.getLogger());
            this.usingMysql = true;
        } else {
            Path yamlPath = plugin.getDataFolder().toPath().resolve("reports.yml");
            this.storage = new YamlReportStorage(yamlPath, plugin.getLogger());
            this.usingMysql = false;
        }

        this.cooldownCleanupTask = startCooldownCleanupTask();
        this.closedCleanupTask = startClosedCleanupTask();
        this.countsRefreshTask = startCountsRefreshTask();

        refreshCountsAsync();
        runClosedCleanupAsync();
    }

    public boolean isUsingMysql() {
        return usingMysql;
    }

    public ReportStorage.ReportCounts getCachedCounts() {
        return cachedCounts.get();
    }

    public long getCooldownRemaining(UUID reporter) {
        int cooldownSeconds = plugin.getMainConfigManager().getReportCooldownSeconds();
        if (cooldownSeconds <= 0) {
            return 0;
        }
        Long last = cooldowns.get(reporter);
        if (last == null) {
            return 0;
        }
        long elapsedSeconds = (System.currentTimeMillis() - last) / 1000;
        long remaining = cooldownSeconds - elapsedSeconds;
        if (remaining <= 0) {
            cooldowns.remove(reporter);
            return 0;
        }
        return Math.max(remaining, 0);
    }

    public void markReported(UUID reporter) {
        cooldowns.put(reporter, System.currentTimeMillis());
    }

    public void clearCooldown(UUID reporter) {
        cooldowns.remove(reporter);
    }

    public ReportRecordMeta recordReport(String reporterName, UUID reporterUuid, String targetName, UUID targetUuid,
            String reason, String world, int x, int y, int z) {
        ReportRecord record = createReportSync(reporterName, reporterUuid, targetName, targetUuid,
                reason, world, x, y, z);
        return new ReportRecordMeta(record.id(), record.sequentialIndex(),
                record.createdAtEpochMillis(), record.timestamp());
    }

    public CompletableFuture<ReportRecord> createReportAsync(String reporterName, UUID reporterUuid,
            String targetName, UUID targetUuid, String reason, String world, int x, int y, int z) {
        CompletableFuture<ReportRecord> future = new CompletableFuture<>();
        FoliaCompat.runAsync(plugin, () -> {
            try {
                ReportRecord record = createReportSync(reporterName, reporterUuid, targetName, targetUuid,
                        reason, world, x, y, z);
                future.complete(record);
            } catch (Throwable throwable) {
                future.completeExceptionally(throwable);
            }
        });
        return future;
    }

    private ReportRecord createReportSync(String reporterName, UUID reporterUuid, String targetName, UUID targetUuid,
            String reason, String world, int x, int y, int z) {
        String serverId = plugin.getMainConfigManager().getDbServerId();
        if (!plugin.getMainConfigManager().isReportStorageEnabled()) {
            long now = System.currentTimeMillis();
            return new ReportRecord(
                    UUID.randomUUID().toString(),
                    transientSequence.getAndIncrement(),
                    reporterName, reporterUuid, targetName, targetUuid,
                    reason, world, x, y, z, serverId,
                    now, new SimpleDateFormat("dd/MM/yyyy HH:mm").format(new Date(now)),
                    ReportStatus.OPEN, null, null, 0L, null, null, 0L, false);
        }

        ReportRecord record = storage.createReport(reporterName, reporterUuid, targetName, targetUuid,
                reason, world, x, y, z, serverId);
        updateCachedCountsFromStorage();
        return record;
    }

    public CompletableFuture<List<ReportRecord>> findAllAsync() {
        CompletableFuture<List<ReportRecord>> future = new CompletableFuture<>();
        FoliaCompat.runAsync(plugin, () -> {
            try {
                List<ReportRecord> list = storage.findAll();
                updateCachedCountsFromList(list);
                future.complete(list);
            } catch (Throwable throwable) {
                future.completeExceptionally(throwable);
            }
        });
        return future;
    }

    public CompletableFuture<Optional<ReportRecord>> findByIdAsync(String reportId) {
        CompletableFuture<Optional<ReportRecord>> future = new CompletableFuture<>();
        FoliaCompat.runAsync(plugin, () -> {
            try {
                future.complete(storage.findById(reportId));
            } catch (Throwable throwable) {
                future.completeExceptionally(throwable);
            }
        });
        return future;
    }

    public CompletableFuture<Optional<ReportRecord>> findBySequenceAsync(long sequence) {
        CompletableFuture<Optional<ReportRecord>> future = new CompletableFuture<>();
        FoliaCompat.runAsync(plugin, () -> {
            try {
                future.complete(storage.findBySequence(sequence));
            } catch (Throwable throwable) {
                future.completeExceptionally(throwable);
            }
        });
        return future;
    }

    Optional<ReportRecord> findByIdBlocking(String reportId) {
        return storage.findById(reportId);
    }

    List<ReportRecord> findAllBlocking() {
        List<ReportRecord> list = storage.findAll();
        updateCachedCountsFromList(list);
        return list;
    }

    public CompletableFuture<ReportStorage.ActionResult> claimReportAsync(Player staff, String reportId) {
        UUID staffUuid = staff.getUniqueId();
        String staffName = staff.getName();
        boolean override = hasOverridePermission(staff);

        CompletableFuture<ReportStorage.ActionResult> future = new CompletableFuture<>();
        FoliaCompat.runAsync(plugin, () -> {
            try {
                ReportStorage.ActionResult result = storage.claimReport(reportId, staffUuid, staffName, override);
                if (result.isSuccess() && result.report() != null) {
                    updateCachedCountsFromStorage();
                    ReportRecord report = result.report();
                    FoliaCompat.runGlobal(plugin, () -> broadcastStaffReportAction(
                            plugin.getMainConfigManager().getReportsClaimBroadcast(), report, staffName, null,
                            staffUuid));
                    sendDiscordReportAction("claimed", report, staffName, null);
                }
                future.complete(result);
            } catch (Throwable throwable) {
                future.completeExceptionally(throwable);
            }
        });
        return future;
    }

    public CompletableFuture<ReportStorage.ActionResult> unclaimReportAsync(Player staff, String reportId) {
        UUID staffUuid = staff.getUniqueId();
        String staffName = staff.getName();
        boolean override = hasOverridePermission(staff);

        CompletableFuture<ReportStorage.ActionResult> future = new CompletableFuture<>();
        FoliaCompat.runAsync(plugin, () -> {
            try {
                ReportStorage.ActionResult result = storage.unclaimReport(reportId, staffUuid, staffName, override);
                if (result.isSuccess() && result.report() != null) {
                    updateCachedCountsFromStorage();
                    ReportRecord report = result.report();
                    FoliaCompat.runGlobal(plugin, () -> broadcastStaffReportAction(
                            plugin.getMainConfigManager().getReportsUnclaimBroadcast(), report, staffName, null,
                            staffUuid));
                }
                future.complete(result);
            } catch (Throwable throwable) {
                future.completeExceptionally(throwable);
            }
        });
        return future;
    }

    public CompletableFuture<ReportStorage.ActionResult> closeReportAsync(Player staff, String reportId,
            ReportStatus targetStatus) {
        UUID staffUuid = staff.getUniqueId();
        String staffName = staff.getName();
        boolean override = hasOverridePermission(staff);
        boolean notifyReporter = plugin.getMainConfigManager().isReportNotifyReporterOnClose();

        CompletableFuture<ReportStorage.ActionResult> future = new CompletableFuture<>();
        FoliaCompat.runAsync(plugin, () -> {
            try {
                ReportStorage.ActionResult result = storage.closeReport(
                        reportId, targetStatus, staffUuid, staffName, override, !notifyReporter);
                if (result.isSuccess() && result.report() != null) {
                    updateCachedCountsFromStorage();
                    ReportRecord report = result.report();
                    MainConfigManager cfg = plugin.getMainConfigManager();
                    String broadcastTemplate = targetStatus == ReportStatus.RESOLVED
                            ? cfg.getReportsResolveBroadcast()
                            : cfg.getReportsRejectBroadcast();
                    FoliaCompat.runGlobal(plugin, () -> {
                        broadcastStaffReportAction(broadcastTemplate, report, staffName, null, staffUuid);
                        if (notifyReporter) {
                            deliverToOnlineReporterIfPresent(report);
                        }
                    });
                    String webhookKey = targetStatus == ReportStatus.RESOLVED ? "resolved" : "rejected";
                    sendDiscordReportAction(webhookKey, report, staffName, null);
                }
                future.complete(result);
            } catch (Throwable throwable) {
                future.completeExceptionally(throwable);
            }
        });
        return future;
    }

    public CompletableFuture<Boolean> deleteReportAsync(String reportId) {
        CompletableFuture<Boolean> future = new CompletableFuture<>();
        FoliaCompat.runAsync(plugin, () -> {
            try {
                boolean deleted = storage.deleteReport(reportId);
                if (deleted) {
                    updateCachedCountsFromStorage();
                }
                future.complete(deleted);
            } catch (Throwable throwable) {
                future.completeExceptionally(throwable);
            }
        });
        return future;
    }

    public CompletableFuture<Integer> purgeClosedReportsAsync() {
        CompletableFuture<Integer> future = new CompletableFuture<>();
        FoliaCompat.runAsync(plugin, () -> {
            try {
                int removed = storage.purgeClosedReports();
                if (removed > 0) {
                    updateCachedCountsFromStorage();
                }
                future.complete(removed);
            } catch (Throwable throwable) {
                future.completeExceptionally(throwable);
            }
        });
        return future;
    }

    public void handleStaffPunishmentApplied(String staffActorName, String targetName, String punishmentAction) {
        if (!plugin.isEnabled() || !plugin.isModuleEnabled("reports")) {
            return;
        }
        MainConfigManager cfg = plugin.getMainConfigManager();
        if (!cfg.isReportEnabled() || !cfg.isReportStorageEnabled() || !cfg.isReportAutoResolveOnSanction()) {
            return;
        }
        if (staffActorName == null || staffActorName.isBlank() || "CONSOLE".equalsIgnoreCase(staffActorName)) {
            return;
        }
        if (targetName == null || targetName.isBlank()) {
            return;
        }

        Player onlineStaff = Bukkit.getPlayerExact(staffActorName);
        UUID staffUuid = onlineStaff != null ? onlineStaff.getUniqueId() : null;
        Player onlineTarget = Bukkit.getPlayerExact(targetName);
        UUID targetUuid = onlineTarget != null ? onlineTarget.getUniqueId() : null;
        boolean notifyReporter = cfg.isReportNotifyReporterOnClose();
        String normalizedAction = normalizePunishmentAction(punishmentAction);

        FoliaCompat.runAsync(plugin, () -> {
            List<ReportRecord> resolvedReports = storage.resolveClaimedReportsForTarget(
                    staffUuid, staffActorName, targetName, targetUuid, !notifyReporter);
            if (resolvedReports.isEmpty()) {
                return;
            }
            updateCachedCountsFromStorage();

            for (ReportRecord report : resolvedReports) {
                sendDiscordReportAction("resolved", report, staffActorName, normalizedAction);
            }

            FoliaCompat.runGlobal(plugin, () -> {
                Player staffPlayer = staffUuid != null ? Bukkit.getPlayer(staffUuid)
                        : Bukkit.getPlayerExact(staffActorName);

                for (ReportRecord report : resolvedReports) {
                    if (staffPlayer != null && staffPlayer.isOnline()) {
                        FoliaCompat.runForEntity(plugin, staffPlayer, () -> {
                            String msg = cfg.getPrefix() + applyReportPlaceholders(
                                    cfg.getReportsAutoResolveStaff(), report, staffActorName, normalizedAction);
                            staffPlayer.sendMessage(MessageUtils.getColoredMessage(msg));
                            var loc = staffPlayer.getLocation();
                            if (loc != null) {
                                staffPlayer.playSound(loc, Objects.requireNonNull(Sound.ENTITY_EXPERIENCE_ORB_PICKUP),
                                        0.8f, 1.4f);
                            }
                        });
                    }

                    broadcastStaffReportAction(cfg.getReportsAutoResolveBroadcast(), report,
                            staffActorName, normalizedAction, staffUuid);

                    if (notifyReporter) {
                        deliverToOnlineReporterIfPresent(report);
                    }
                }
            });
        });
    }

    public void deliverPendingReporterNotifications(Player joiningPlayer) {
        if (joiningPlayer == null || !plugin.isEnabled() || !plugin.isModuleEnabled("reports")) {
            return;
        }
        MainConfigManager cfg = plugin.getMainConfigManager();
        if (!cfg.isReportEnabled() || !cfg.isReportStorageEnabled() || !cfg.isReportNotifyReporterOnClose()) {
            return;
        }

        UUID playerUuid = joiningPlayer.getUniqueId();
        FoliaCompat.runForEntityLater(plugin, joiningPlayer, () -> {
            if (!joiningPlayer.isOnline()) {
                return;
            }
            FoliaCompat.runAsync(plugin, () -> {
                List<ReportRecord> pending = storage.consumePendingReporterNotifications(playerUuid);
                if (pending.isEmpty()) {
                    return;
                }
                FoliaCompat.runForEntity(plugin, joiningPlayer, () -> {
                    if (!joiningPlayer.isOnline()) {
                        return;
                    }
                    for (ReportRecord report : pending) {
                        sendReporterClosureMessage(joiningPlayer, report);
                    }
                    var loc = joiningPlayer.getLocation();
                    if (loc != null) {
                        joiningPlayer.playSound(loc, Objects.requireNonNull(Sound.BLOCK_NOTE_BLOCK_CHIME), 0.8f, 1.3f);
                    }
                });
            });
        }, JOIN_NOTIFICATION_DELAY_TICKS);
    }

    private void deliverToOnlineReporterIfPresent(ReportRecord report) {
        if (report.reporterUuid() == null) {
            return;
        }
        Player reporter = Bukkit.getPlayer(report.reporterUuid());
        if (reporter == null || !reporter.isOnline()) {
            return;
        }

        FoliaCompat.runForEntity(plugin, reporter, () -> {
            if (!reporter.isOnline()) {
                return;
            }
            sendReporterClosureMessage(reporter, report);
            var loc = reporter.getLocation();
            if (loc != null) {
                reporter.playSound(loc, Objects.requireNonNull(Sound.BLOCK_NOTE_BLOCK_CHIME), 0.8f, 1.3f);
            }
            FoliaCompat.runAsync(plugin, () -> storage.markReporterNotified(report.id()));
        });
    }

    private void sendReporterClosureMessage(Player reporter, ReportRecord report) {
        MainConfigManager cfg = plugin.getMainConfigManager();
        boolean showStaff = cfg.isReportShowStaffNameToReporter();
        String template;
        if (report.status() == ReportStatus.RESOLVED) {
            template = showStaff ? cfg.getReportsReporterResolved() : cfg.getReportsReporterResolvedAnonymous();
        } else {
            template = showStaff ? cfg.getReportsReporterRejected() : cfg.getReportsReporterRejectedAnonymous();
        }
        String handledBy = report.handledByName() != null ? report.handledByName() : "Staff";
        String rendered = cfg.getPrefix() + applyReportPlaceholders(template, report, handledBy, null);
        reporter.sendMessage(MessageUtils.getColoredMessage(rendered));
    }

    @SuppressWarnings("unused")
    private void broadcastStaffReportAction(String template, ReportRecord report, String staffName, String action) {
        broadcastStaffReportAction(template, report, staffName, action, null);
    }

    private void broadcastStaffReportAction(String template, ReportRecord report, String staffName,
            String action, UUID excludedStaffUuid) {
        MainConfigManager cfg = plugin.getMainConfigManager();
        if (!cfg.isReportNotifyEnabled() || template == null || template.isBlank()) {
            return;
        }
        String notifyPermission = cfg.getReportNotifyPermission();
        String formatted = MessageUtils.getColoredMessage(
                cfg.getPrefix() + applyReportPlaceholders(template, report, staffName, action));

        for (Player online : Bukkit.getOnlinePlayers()) {
            if (online == null) {
                continue;
            }
            if (excludedStaffUuid != null && excludedStaffUuid.equals(online.getUniqueId())) {
                continue;
            }
            if (notifyPermission != null && !notifyPermission.isEmpty()
                    && !online.hasPermission(notifyPermission)
                    && !online.hasPermission("maxstaff.admin")
                    && !online.hasPermission("maxstaff.reports.view")) {
                continue;
            }
            online.sendMessage(formatted);
        }
    }

    private void sendDiscordReportAction(String actionType, ReportRecord report, String staffName,
            String punishmentAction) {
        if (plugin.getDiscordManager() == null) {
            return;
        }
        String resolution = punishmentAction != null && !punishmentAction.isBlank()
                ? "Auto-resolved (" + punishmentAction + ")"
                : report.status().name();
        plugin.getDiscordManager().sendReportActionWebhook(actionType, report, staffName, resolution);
    }

    private String applyReportPlaceholders(String template, ReportRecord report, String staffName, String action) {
        if (template == null) {
            return "";
        }
        return template
                .replace("{id}", report.id())
                .replace("{sequence}", String.valueOf(report.sequentialIndex()))
                .replace("{reporter}", report.reporterName() != null ? report.reporterName() : "Unknown")
                .replace("{target}", report.targetName() != null ? report.targetName() : "Unknown")
                .replace("{reason}", report.reason() != null ? report.reason() : "")
                .replace("{world}", report.world() != null ? report.world() : "world")
                .replace("{x}", String.valueOf(report.x()))
                .replace("{y}", String.valueOf(report.y()))
                .replace("{z}", String.valueOf(report.z()))
                .replace("{server}", report.serverId() != null ? report.serverId() : "")
                .replace("{status}", report.status().name())
                .replace("{staff}", staffName != null ? staffName : "Staff")
                .replace("{action}", action != null ? action : "");
    }

    private boolean hasOverridePermission(Player staff) {
        return staff.hasPermission("maxstaff.admin") || staff.hasPermission("maxstaff.reports.override");
    }

    private String normalizePunishmentAction(String rawAction) {
        if (rawAction == null || rawAction.isBlank()) {
            return "SANCTION";
        }
        return switch (rawAction.toUpperCase()) {
            case "KICK_GLOBAL" -> "KICK";
            case "BAN_IP", "BAN-IP" -> "BAN-IP";
            default -> rawAction.toUpperCase();
        };
    }

    public void refreshCountsAsync() {
        if (!plugin.isEnabled() || !plugin.getMainConfigManager().isReportStorageEnabled()) {
            return;
        }
        FoliaCompat.runAsync(plugin, this::updateCachedCountsFromStorage);
    }

    private void updateCachedCountsFromStorage() {
        cachedCounts.set(storage.getCounts());
    }

    private void updateCachedCountsFromList(List<ReportRecord> list) {
        int open = 0;
        int claimed = 0;
        int closed = 0;
        for (ReportRecord record : list) {
            switch (record.status()) {
                case OPEN -> open++;
                case CLAIMED -> claimed++;
                case RESOLVED, REJECTED -> closed++;
            }
        }
        cachedCounts.set(new ReportStorage.ReportCounts(open, claimed, closed, list.size()));
    }

    public void runClosedCleanupAsync() {
        MainConfigManager cfg = plugin.getMainConfigManager();
        if (!plugin.isEnabled() || !cfg.isReportStorageEnabled() || !cfg.isReportCleanupEnabled()) {
            return;
        }
        int maxAgeDays = cfg.getReportCleanupClosedMaxAgeDays();
        if (maxAgeDays <= 0) {
            return;
        }
        long cutoff = System.currentTimeMillis() - (maxAgeDays * 24L * 60L * 60L * 1000L);
        FoliaCompat.runAsync(plugin, () -> {
            int removed = storage.cleanupClosedReportsOlderThan(cutoff);
            if (removed > 0) {
                updateCachedCountsFromStorage();
                plugin.getLogger().info("Cleaned up " + removed + " expired closed report(s).");
            }
        });
    }

    private WrappedTask startCooldownCleanupTask() {
        return FoliaCompat.runAsyncTimer(plugin, () -> {
            int cooldownSeconds = plugin.getMainConfigManager().getReportCooldownSeconds();
            if (cooldownSeconds <= 0 || cooldowns.isEmpty()) {
                return;
            }

            long now = System.currentTimeMillis();
            long cooldownMillis = cooldownSeconds * 1000L;
            cooldowns.entrySet().removeIf(entry -> (now - entry.getValue()) >= cooldownMillis);
        }, 20L * 60L, 20L * 60L);
    }

    private WrappedTask startClosedCleanupTask() {
        return FoliaCompat.runAsyncTimer(plugin, this::runClosedCleanupAsync,
                CLEANUP_INTERVAL_TICKS, CLEANUP_INTERVAL_TICKS);
    }

    private WrappedTask startCountsRefreshTask() {
        if (!usingMysql) {
            return null;
        }
        return FoliaCompat.runAsyncTimer(plugin, this::updateCachedCountsFromStorage,
                MYSQL_COUNTS_REFRESH_TICKS, MYSQL_COUNTS_REFRESH_TICKS);
    }

    public void shutdown() {
        if (cooldownCleanupTask != null) {
            cooldownCleanupTask.cancel();
        }
        if (closedCleanupTask != null) {
            closedCleanupTask.cancel();
        }
        if (countsRefreshTask != null) {
            countsRefreshTask.cancel();
        }
        storage.flush();
        cooldowns.clear();
    }
}
