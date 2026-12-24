package org.zkaleejoo.managers;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import java.util.logging.Logger;

public class YamlReportStorage implements ReportStorage {

    private static final int SCHEMA_VERSION = 3;
    private static final Comparator<ReportRecord> NEWEST_FIRST = Comparator
            .comparingLong(ReportRecord::createdAtEpochMillis).reversed()
            .thenComparing(Comparator.comparingLong(ReportRecord::sequentialIndex).reversed());

    private final Path filePath;
    private final Logger logger;
    private final Map<String, ReportRecord> reports = new LinkedHashMap<>();
    private final AtomicLong nextSequence = new AtomicLong(1L);
    private boolean dirty = false;

    public YamlReportStorage(Path filePath, Logger logger) {
        this.filePath = filePath;
        this.logger = logger;
        loadFromDisk();
    }

    private synchronized void loadFromDisk() {
        reports.clear();
        if (!Files.exists(filePath)) {
            nextSequence.set(1L);
            return;
        }

        YamlConfiguration config = YamlConfiguration.loadConfiguration(filePath.toFile());
        long maxExistingSequence = 0L;

        ConfigurationSection reportsSection = config.getConfigurationSection("reports");
        if (reportsSection != null) {
            for (String key : reportsSection.getKeys(false)) {
                ConfigurationSection entry = reportsSection.getConfigurationSection(key);
                if (entry == null) {
                    continue;
                }

                String id = entry.getString("id", key);
                long sequence = entry.getLong("sequential-index", 0L);
                if (sequence <= 0L) {
                    sequence = maxExistingSequence + 1L;
                }
                if (sequence > maxExistingSequence) {
                    maxExistingSequence = sequence;
                }

                String reporterName = entry.getString("reporter", "Unknown");
                UUID reporterUuid = parseUuid(entry.getString("reporter-uuid"));
                String targetName = entry.getString("target", "Unknown");
                UUID targetUuid = parseUuid(entry.getString("target-uuid"));
                String reason = entry.getString("reason", "");
                String world = entry.getString("world", "world");
                int x = entry.getInt("x", 0);
                int y = entry.getInt("y", 0);
                int z = entry.getInt("z", 0);
                String serverId = entry.getString("server-id", "");
                long createdAt = entry.getLong("created-at-epoch-ms", System.currentTimeMillis());
                String timestamp = entry.getString("timestamp", formatTimestamp(createdAt));
                ReportStatus status = ReportStatus.fromString(entry.getString("status"));
                String claimedByName = entry.getString("claimed-by");
                UUID claimedByUuid = parseUuid(entry.getString("claimed-by-uuid"));
                long claimedAt = entry.getLong("claimed-at-epoch-ms", 0L);
                String handledByName = entry.getString("handled-by");
                UUID handledByUuid = parseUuid(entry.getString("handled-by-uuid"));
                long resolvedAt = entry.getLong("resolved-at-epoch-ms", 0L);
                boolean reporterNotified = entry.contains("reporter-notified")
                        ? entry.getBoolean("reporter-notified", false)
                        : status.isClosed();

                reports.put(id, new ReportRecord(
                        id, sequence, reporterName, reporterUuid, targetName, targetUuid,
                        reason, world, x, y, z, serverId, createdAt, timestamp,
                        status, claimedByName, claimedByUuid, claimedAt,
                        handledByName, handledByUuid, resolvedAt, reporterNotified));
            }
        }

        long configuredNext = config.getLong("reports-meta.next-sequence", -1L);
        nextSequence.set(Math.max(configuredNext, maxExistingSequence + 1L));
    }

    @Override
    public synchronized ReportRecord createReport(String reporterName, UUID reporterUuid, String targetName,
            UUID targetUuid, String reason, String world, int x, int y, int z, String serverId) {
        String id = UUID.randomUUID().toString();
        long sequence = nextSequence.getAndIncrement();
        long now = System.currentTimeMillis();
        String timestamp = formatTimestamp(now);

        ReportRecord record = new ReportRecord(
                id, sequence,
                safe(reporterName, "Unknown"), reporterUuid,
                safe(targetName, "Unknown"), targetUuid,
                safe(reason, ""),
                safe(world, "world"), x, y, z,
                safe(serverId, ""),
                now, timestamp,
                ReportStatus.OPEN,
                null, null, 0L,
                null, null, 0L,
                false);

        reports.put(id, record);
        saveSnapshotLocked();
        return record;
    }

    @Override
    public synchronized Optional<ReportRecord> findById(String reportId) {
        if (reportId == null || reportId.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(reports.get(reportId));
    }

    @Override
    public synchronized Optional<ReportRecord> findBySequence(long sequence) {
        if (sequence <= 0L) {
            return Optional.empty();
        }
        for (ReportRecord record : reports.values()) {
            if (record.sequentialIndex() == sequence) {
                return Optional.of(record);
            }
        }
        return Optional.empty();
    }

    @Override
    public synchronized List<ReportRecord> findAll() {
        List<ReportRecord> list = new ArrayList<>(reports.values());
        list.sort(NEWEST_FIRST);
        return list;
    }

    @Override
    public synchronized ActionResult claimReport(String reportId, UUID staffUuid, String staffName, boolean override) {
        ReportRecord current = reports.get(reportId);
        if (current == null) {
            return ActionResult.failure(ActionStatus.NOT_FOUND);
        }
        if (current.status().isClosed()) {
            return ActionResult.failure(ActionStatus.ALREADY_CLOSED, current, current.handledByName());
        }
        if (current.isTarget(staffUuid, staffName) && !override) {
            return ActionResult.failure(ActionStatus.SELF_REPORT_RESTRICTED, current, null);
        }
        if (current.status() == ReportStatus.CLAIMED) {
            if (current.isClaimedBy(staffUuid, staffName)) {
                return ActionResult.failure(ActionStatus.ALREADY_CLAIMED, current, current.claimedByName());
            }
            if (!override) {
                return ActionResult.failure(ActionStatus.ALREADY_CLAIMED, current, current.claimedByName());
            }
        }

        ReportRecord updated = current.withClaimed(staffUuid, staffName, System.currentTimeMillis());
        reports.put(reportId, updated);
        saveSnapshotLocked();
        return ActionResult.success(updated);
    }

    @Override
    public synchronized ActionResult unclaimReport(String reportId, UUID staffUuid, String staffName,
            boolean override) {
        ReportRecord current = reports.get(reportId);
        if (current == null) {
            return ActionResult.failure(ActionStatus.NOT_FOUND);
        }
        if (current.status().isClosed()) {
            return ActionResult.failure(ActionStatus.ALREADY_CLOSED, current, current.handledByName());
        }
        if (current.status() != ReportStatus.CLAIMED) {
            return ActionResult.failure(ActionStatus.NOT_CLAIMED, current, null);
        }
        if (!current.isClaimedBy(staffUuid, staffName) && !override) {
            return ActionResult.failure(ActionStatus.CLAIMED_BY_OTHER, current, current.claimedByName());
        }

        ReportRecord updated = current.withUnclaimed();
        reports.put(reportId, updated);
        saveSnapshotLocked();
        return ActionResult.success(updated);
    }

    @Override
    public synchronized ActionResult closeReport(String reportId, ReportStatus newStatus, UUID staffUuid,
            String staffName, boolean override, boolean reporterAlreadyNotified) {
        if (newStatus == null || !newStatus.isClosed()) {
            throw new IllegalArgumentException("closeReport requires RESOLVED or REJECTED status");
        }

        ReportRecord current = reports.get(reportId);
        if (current == null) {
            return ActionResult.failure(ActionStatus.NOT_FOUND);
        }
        if (current.status().isClosed()) {
            return ActionResult.failure(ActionStatus.ALREADY_CLOSED, current, current.handledByName());
        }
        if (current.isTarget(staffUuid, staffName) && !override) {
            return ActionResult.failure(ActionStatus.SELF_REPORT_RESTRICTED, current, null);
        }
        if (current.status() == ReportStatus.CLAIMED
                && !current.isClaimedBy(staffUuid, staffName)
                && !override) {
            return ActionResult.failure(ActionStatus.CLAIMED_BY_OTHER, current, current.claimedByName());
        }

        ReportRecord updated = current.withClosed(newStatus, staffUuid, staffName,
                System.currentTimeMillis(), reporterAlreadyNotified);
        reports.put(reportId, updated);
        saveSnapshotLocked();
        return ActionResult.success(updated);
    }

    @Override
    public synchronized List<ReportRecord> resolveClaimedReportsForTarget(UUID staffUuid, String staffName,
            String targetName, UUID targetUuid, boolean reporterAlreadyNotified) {
        List<ReportRecord> resolved = new ArrayList<>();
        long now = System.currentTimeMillis();

        for (Map.Entry<String, ReportRecord> entry : reports.entrySet()) {
            ReportRecord record = entry.getValue();
            if (record.status() != ReportStatus.CLAIMED) {
                continue;
            }
            if (!record.isClaimedBy(staffUuid, staffName)) {
                continue;
            }
            if (!record.isTarget(targetUuid, targetName)) {
                continue;
            }

            ReportRecord updated = record.withClosed(ReportStatus.RESOLVED, staffUuid, staffName,
                    now, reporterAlreadyNotified);
            entry.setValue(updated);
            resolved.add(updated);
        }

        if (!resolved.isEmpty()) {
            saveSnapshotLocked();
        }
        resolved.sort(NEWEST_FIRST);
        return resolved;
    }

    @Override
    public synchronized boolean markReporterNotified(String reportId) {
        ReportRecord current = reports.get(reportId);
        if (current == null || current.reporterNotified()) {
            return false;
        }
        reports.put(reportId, current.withReporterNotified(true));
        saveSnapshotLocked();
        return true;
    }

    @Override
    public synchronized List<ReportRecord> consumePendingReporterNotifications(UUID reporterUuid) {
        if (reporterUuid == null) {
            return List.of();
        }
        List<ReportRecord> pending = new ArrayList<>();
        for (Map.Entry<String, ReportRecord> entry : reports.entrySet()) {
            ReportRecord record = entry.getValue();
            if (record.status().isClosed()
                    && !record.reporterNotified()
                    && reporterUuid.equals(record.reporterUuid())) {
                ReportRecord notified = record.withReporterNotified(true);
                entry.setValue(notified);
                pending.add(notified);
            }
        }
        if (!pending.isEmpty()) {
            saveSnapshotLocked();
            pending.sort(Comparator.comparingLong(ReportRecord::resolvedAtEpochMillis)
                    .thenComparingLong(ReportRecord::sequentialIndex));
        }
        return pending;
    }

    @Override
    public synchronized boolean deleteReport(String reportId) {
        if (reportId == null || reports.remove(reportId) == null) {
            return false;
        }
        saveSnapshotLocked();
        return true;
    }

    @Override
    public synchronized int purgeClosedReports() {
        int removed = 0;
        var iterator = reports.entrySet().iterator();
        while (iterator.hasNext()) {
            if (iterator.next().getValue().status().isClosed()) {
                iterator.remove();
                removed++;
            }
        }
        if (removed > 0) {
            saveSnapshotLocked();
        }
        return removed;
    }

    @Override
    public synchronized int cleanupClosedReportsOlderThan(long cutoffEpochMillis) {
        int removed = 0;
        var iterator = reports.entrySet().iterator();
        while (iterator.hasNext()) {
            ReportRecord record = iterator.next().getValue();
            if (!record.status().isClosed()) {
                continue;
            }
            long referenceTime = record.resolvedAtEpochMillis() > 0L
                    ? record.resolvedAtEpochMillis()
                    : record.createdAtEpochMillis();
            if (referenceTime < cutoffEpochMillis) {
                iterator.remove();
                removed++;
            }
        }
        if (removed > 0) {
            saveSnapshotLocked();
        }
        return removed;
    }

    @Override
    public synchronized ReportCounts getCounts() {
        int open = 0;
        int claimed = 0;
        int closed = 0;
        for (ReportRecord record : reports.values()) {
            switch (record.status()) {
                case OPEN -> open++;
                case CLAIMED -> claimed++;
                case RESOLVED, REJECTED -> closed++;
            }
        }
        return new ReportCounts(open, claimed, closed, reports.size());
    }

    @Override
    public synchronized void flush() {
        if (dirty) {
            saveSnapshotLocked();
        }
    }

    private void saveSnapshotLocked() {
        YamlConfiguration config = new YamlConfiguration();
        config.set("reports-meta.next-sequence", nextSequence.get());
        config.set("reports-meta.storage", "yaml");
        config.set("reports-meta.schema-version", SCHEMA_VERSION);

        for (ReportRecord record : reports.values()) {
            String base = "reports." + record.id();
            config.set(base + ".id", record.id());
            config.set(base + ".sequential-index", record.sequentialIndex());
            config.set(base + ".reporter", record.reporterName());
            config.set(base + ".reporter-uuid", uuidToString(record.reporterUuid()));
            config.set(base + ".target", record.targetName());
            config.set(base + ".target-uuid", uuidToString(record.targetUuid()));
            config.set(base + ".reason", record.reason());
            config.set(base + ".world", record.world());
            config.set(base + ".x", record.x());
            config.set(base + ".y", record.y());
            config.set(base + ".z", record.z());
            config.set(base + ".server-id", record.serverId());
            config.set(base + ".created-at-epoch-ms", record.createdAtEpochMillis());
            config.set(base + ".timestamp", record.timestamp());
            config.set(base + ".status", record.status().name());
            config.set(base + ".claimed-by", record.claimedByName());
            config.set(base + ".claimed-by-uuid", uuidToString(record.claimedByUuid()));
            config.set(base + ".claimed-at-epoch-ms", record.claimedAtEpochMillis());
            config.set(base + ".handled-by", record.handledByName());
            config.set(base + ".handled-by-uuid", uuidToString(record.handledByUuid()));
            config.set(base + ".resolved-at-epoch-ms", record.resolvedAtEpochMillis());
            config.set(base + ".reporter-notified", record.reporterNotified());
        }

        try {
            writeSnapshot(filePath, config.saveToString());
            dirty = false;
        } catch (IOException e) {
            dirty = true;
            if (logger != null) {
                logger.log(Level.SEVERE, "Could not save reports.yml", e);
            }
        }
    }

    static void writeSnapshot(Path targetPath, String yamlContent) throws IOException {
        Path parent = targetPath.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path tempFile = Files.createTempFile(parent != null ? parent : Path.of("."), "reports-", ".tmp");
        try {
            Files.writeString(tempFile, yamlContent, StandardCharsets.UTF_8);
            try {
                Files.move(tempFile, targetPath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(tempFile, targetPath, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tempFile);
        }
    }

    private static String formatTimestamp(long epochMillis) {
        return new SimpleDateFormat("dd/MM/yyyy HH:mm").format(new Date(epochMillis));
    }

    private static UUID parseUuid(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static String uuidToString(UUID uuid) {
        return uuid != null ? uuid.toString() : null;
    }

    private static String safe(String value, String fallback) {
        return value == null ? fallback : value;
    }
}
