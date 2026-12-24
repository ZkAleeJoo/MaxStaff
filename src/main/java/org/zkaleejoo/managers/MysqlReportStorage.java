package org.zkaleejoo.managers;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

public class MysqlReportStorage implements ReportStorage {

    @FunctionalInterface
    public interface ConnectionSupplier {
        Connection get() throws SQLException;
    }

    private static final String SELECT_COLUMNS =
            "id, sequential_index, reporter_name, reporter_uuid, target_name, target_uuid, "
                    + "reason, world, x, y, z, server_id, created_at, timestamp_label, status, "
                    + "claimed_by_name, claimed_by_uuid, claimed_at, handled_by_name, handled_by_uuid, "
                    + "resolved_at, reporter_notified";

    private final ConnectionSupplier connectionSupplier;
    private final Logger logger;

    public MysqlReportStorage(ConnectionSupplier connectionSupplier, Logger logger) {
        this.connectionSupplier = connectionSupplier;
        this.logger = logger;
    }

    @Override
    public ReportRecord createReport(String reporterName, UUID reporterUuid, String targetName, UUID targetUuid,
            String reason, String world, int x, int y, int z, String serverId) {
        String id = UUID.randomUUID().toString();
        long now = System.currentTimeMillis();
        String timestamp = formatTimestamp(now);
        long sequence = 1L;

        String sql = "INSERT INTO MaxStaff_reports ("
                + "id, reporter_name, reporter_uuid, target_name, target_uuid, reason, "
                + "world, x, y, z, server_id, created_at, timestamp_label, status, "
                + "claimed_at, resolved_at, reporter_notified"
                + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'OPEN', 0, 0, FALSE)";

        try (Connection conn = connectionSupplier.get();
                PreparedStatement ps = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, id);
            ps.setString(2, safe(reporterName, "Unknown"));
            ps.setString(3, uuidToString(reporterUuid));
            ps.setString(4, safe(targetName, "Unknown"));
            ps.setString(5, uuidToString(targetUuid));
            ps.setString(6, safe(reason, ""));
            ps.setString(7, safe(world, "world"));
            ps.setInt(8, x);
            ps.setInt(9, y);
            ps.setInt(10, z);
            ps.setString(11, safe(serverId, ""));
            ps.setLong(12, now);
            ps.setString(13, timestamp);
            ps.executeUpdate();

            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (keys.next()) {
                    sequence = keys.getLong(1);
                }
            }
        } catch (SQLException e) {
            logSqlError("Could not insert report in MySQL", e);
        }

        return new ReportRecord(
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
    }

    @Override
    public Optional<ReportRecord> findById(String reportId) {
        if (reportId == null || reportId.isBlank()) {
            return Optional.empty();
        }
        String sql = "SELECT " + SELECT_COLUMNS + " FROM MaxStaff_reports WHERE id = ? LIMIT 1";
        try (Connection conn = connectionSupplier.get();
                PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, reportId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return Optional.of(mapRow(rs));
                }
            }
        } catch (SQLException e) {
            logSqlError("Could not find report by id", e);
        }
        return Optional.empty();
    }

    @Override
    public Optional<ReportRecord> findBySequence(long sequence) {
        if (sequence <= 0L) {
            return Optional.empty();
        }
        String sql = "SELECT " + SELECT_COLUMNS + " FROM MaxStaff_reports WHERE sequential_index = ? LIMIT 1";
        try (Connection conn = connectionSupplier.get();
                PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, sequence);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return Optional.of(mapRow(rs));
                }
            }
        } catch (SQLException e) {
            logSqlError("Could not find report by sequence", e);
        }
        return Optional.empty();
    }

    @Override
    public List<ReportRecord> findAll() {
        List<ReportRecord> results = new ArrayList<>();
        String sql = "SELECT " + SELECT_COLUMNS
                + " FROM MaxStaff_reports ORDER BY created_at DESC, sequential_index DESC";
        try (Connection conn = connectionSupplier.get();
                PreparedStatement ps = conn.prepareStatement(sql);
                ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                results.add(mapRow(rs));
            }
        } catch (SQLException e) {
            logSqlError("Could not list reports from MySQL", e);
        }
        return results;
    }

    @Override
    public ActionResult claimReport(String reportId, UUID staffUuid, String staffName, boolean override) {
        try (Connection conn = connectionSupplier.get()) {
            Optional<ReportRecord> existingOpt = findById(conn, reportId);
            if (existingOpt.isEmpty()) {
                return ActionResult.failure(ActionStatus.NOT_FOUND);
            }
            ReportRecord current = existingOpt.get();
            if (current.status().isClosed()) {
                return ActionResult.failure(ActionStatus.ALREADY_CLOSED, current, current.handledByName());
            }
            if (current.isTarget(staffUuid, staffName) && !override) {
                return ActionResult.failure(ActionStatus.SELF_REPORT_RESTRICTED, current, null);
            }
            if (current.status() == ReportStatus.CLAIMED) {
                if (current.isClaimedBy(staffUuid, staffName) || !override) {
                    return ActionResult.failure(ActionStatus.ALREADY_CLAIMED, current, current.claimedByName());
                }
            }

            long now = System.currentTimeMillis();
            String updateSql = override
                    ? "UPDATE MaxStaff_reports SET status = 'CLAIMED', claimed_by_name = ?, claimed_by_uuid = ?, "
                            + "claimed_at = ? WHERE id = ? AND status IN ('OPEN', 'CLAIMED')"
                    : "UPDATE MaxStaff_reports SET status = 'CLAIMED', claimed_by_name = ?, claimed_by_uuid = ?, "
                            + "claimed_at = ? WHERE id = ? AND status = 'OPEN'";

            try (PreparedStatement ps = conn.prepareStatement(updateSql)) {
                ps.setString(1, staffName);
                ps.setString(2, uuidToString(staffUuid));
                ps.setLong(3, now);
                ps.setString(4, reportId);
                int updated = ps.executeUpdate();
                if (updated > 0) {
                    return ActionResult.success(current.withClaimed(staffUuid, staffName, now));
                }
            }

            Optional<ReportRecord> latest = findById(conn, reportId);
            if (latest.isEmpty()) {
                return ActionResult.failure(ActionStatus.NOT_FOUND);
            }
            ReportRecord refreshed = latest.get();
            if (refreshed.status().isClosed()) {
                return ActionResult.failure(ActionStatus.ALREADY_CLOSED, refreshed, refreshed.handledByName());
            }
            return ActionResult.failure(ActionStatus.ALREADY_CLAIMED, refreshed, refreshed.claimedByName());
        } catch (SQLException e) {
            logSqlError("Could not claim report in MySQL", e);
            return ActionResult.failure(ActionStatus.STORAGE_ERROR);
        }
    }

    @Override
    public ActionResult unclaimReport(String reportId, UUID staffUuid, String staffName, boolean override) {
        try (Connection conn = connectionSupplier.get()) {
            Optional<ReportRecord> existingOpt = findById(conn, reportId);
            if (existingOpt.isEmpty()) {
                return ActionResult.failure(ActionStatus.NOT_FOUND);
            }
            ReportRecord current = existingOpt.get();
            if (current.status().isClosed()) {
                return ActionResult.failure(ActionStatus.ALREADY_CLOSED, current, current.handledByName());
            }
            if (current.status() != ReportStatus.CLAIMED) {
                return ActionResult.failure(ActionStatus.NOT_CLAIMED, current, null);
            }
            if (!current.isClaimedBy(staffUuid, staffName) && !override) {
                return ActionResult.failure(ActionStatus.CLAIMED_BY_OTHER, current, current.claimedByName());
            }

            String updateSql = override
                    ? "UPDATE MaxStaff_reports SET status = 'OPEN', claimed_by_name = NULL, claimed_by_uuid = NULL, "
                            + "claimed_at = 0 WHERE id = ? AND status = 'CLAIMED'"
                    : "UPDATE MaxStaff_reports SET status = 'OPEN', claimed_by_name = NULL, claimed_by_uuid = NULL, "
                            + "claimed_at = 0 WHERE id = ? AND status = 'CLAIMED' "
                            + "AND (claimed_by_uuid = ? OR LOWER(claimed_by_name) = LOWER(?))";

            try (PreparedStatement ps = conn.prepareStatement(updateSql)) {
                ps.setString(1, reportId);
                if (!override) {
                    ps.setString(2, uuidToString(staffUuid));
                    ps.setString(3, staffName);
                }
                int updated = ps.executeUpdate();
                if (updated > 0) {
                    return ActionResult.success(current.withUnclaimed());
                }
            }

            Optional<ReportRecord> latest = findById(conn, reportId);
            if (latest.isEmpty()) {
                return ActionResult.failure(ActionStatus.NOT_FOUND);
            }
            ReportRecord refreshed = latest.get();
            if (refreshed.status().isClosed()) {
                return ActionResult.failure(ActionStatus.ALREADY_CLOSED, refreshed, refreshed.handledByName());
            }
            if (refreshed.status() != ReportStatus.CLAIMED) {
                return ActionResult.failure(ActionStatus.NOT_CLAIMED, refreshed, null);
            }
            return ActionResult.failure(ActionStatus.CLAIMED_BY_OTHER, refreshed, refreshed.claimedByName());
        } catch (SQLException e) {
            logSqlError("Could not unclaim report in MySQL", e);
            return ActionResult.failure(ActionStatus.STORAGE_ERROR);
        }
    }

    @Override
    public ActionResult closeReport(String reportId, ReportStatus newStatus, UUID staffUuid, String staffName,
            boolean override, boolean reporterAlreadyNotified) {
        if (newStatus == null || !newStatus.isClosed()) {
            throw new IllegalArgumentException("closeReport requires RESOLVED or REJECTED status");
        }

        try (Connection conn = connectionSupplier.get()) {
            Optional<ReportRecord> existingOpt = findById(conn, reportId);
            if (existingOpt.isEmpty()) {
                return ActionResult.failure(ActionStatus.NOT_FOUND);
            }
            ReportRecord current = existingOpt.get();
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

            long now = System.currentTimeMillis();
            String updateSql = override
                    ? "UPDATE MaxStaff_reports SET status = ?, handled_by_name = ?, handled_by_uuid = ?, "
                            + "resolved_at = ?, reporter_notified = ? "
                            + "WHERE id = ? AND status IN ('OPEN', 'CLAIMED')"
                    : "UPDATE MaxStaff_reports SET status = ?, handled_by_name = ?, handled_by_uuid = ?, "
                            + "resolved_at = ?, reporter_notified = ? "
                            + "WHERE id = ? AND (status = 'OPEN' OR (status = 'CLAIMED' "
                            + "AND (claimed_by_uuid = ? OR LOWER(claimed_by_name) = LOWER(?))))";

            try (PreparedStatement ps = conn.prepareStatement(updateSql)) {
                ps.setString(1, newStatus.name());
                ps.setString(2, staffName);
                ps.setString(3, uuidToString(staffUuid));
                ps.setLong(4, now);
                ps.setBoolean(5, reporterAlreadyNotified);
                ps.setString(6, reportId);
                if (!override) {
                    ps.setString(7, uuidToString(staffUuid));
                    ps.setString(8, staffName);
                }
                int updated = ps.executeUpdate();
                if (updated > 0) {
                    return ActionResult.success(current.withClosed(newStatus, staffUuid, staffName,
                            now, reporterAlreadyNotified));
                }
            }

            Optional<ReportRecord> latest = findById(conn, reportId);
            if (latest.isEmpty()) {
                return ActionResult.failure(ActionStatus.NOT_FOUND);
            }
            ReportRecord refreshed = latest.get();
            if (refreshed.status().isClosed()) {
                return ActionResult.failure(ActionStatus.ALREADY_CLOSED, refreshed, refreshed.handledByName());
            }
            return ActionResult.failure(ActionStatus.CLAIMED_BY_OTHER, refreshed, refreshed.claimedByName());
        } catch (SQLException e) {
            logSqlError("Could not close report in MySQL", e);
            return ActionResult.failure(ActionStatus.STORAGE_ERROR);
        }
    }

    @Override
    public List<ReportRecord> resolveClaimedReportsForTarget(UUID staffUuid, String staffName, String targetName,
            UUID targetUuid, boolean reporterAlreadyNotified) {
        List<ReportRecord> resolved = new ArrayList<>();
        try (Connection conn = connectionSupplier.get()) {
            boolean previousAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try {
                List<ReportRecord> matches = new ArrayList<>();
                String selectSql = "SELECT " + SELECT_COLUMNS
                        + " FROM MaxStaff_reports WHERE status = 'CLAIMED' "
                        + "AND ((? IS NOT NULL AND claimed_by_uuid = ?) OR LOWER(claimed_by_name) = LOWER(?)) "
                        + "AND ((? IS NOT NULL AND target_uuid = ?) OR LOWER(target_name) = LOWER(?)) "
                        + "ORDER BY created_at DESC, sequential_index DESC FOR UPDATE";

                String staffUuidStr = uuidToString(staffUuid);
                String targetUuidStr = uuidToString(targetUuid);

                try (PreparedStatement ps = conn.prepareStatement(selectSql)) {
                    ps.setString(1, staffUuidStr);
                    ps.setString(2, staffUuidStr);
                    ps.setString(3, safe(staffName, ""));
                    ps.setString(4, targetUuidStr);
                    ps.setString(5, targetUuidStr);
                    ps.setString(6, safe(targetName, ""));
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            matches.add(mapRow(rs));
                        }
                    }
                }

                long now = System.currentTimeMillis();
                if (!matches.isEmpty()) {
                    String updateSql = "UPDATE MaxStaff_reports SET status = 'RESOLVED', handled_by_name = ?, "
                            + "handled_by_uuid = ?, resolved_at = ?, reporter_notified = ? WHERE id = ?";
                    try (PreparedStatement update = conn.prepareStatement(updateSql)) {
                        for (ReportRecord record : matches) {
                            update.setString(1, staffName);
                            update.setString(2, staffUuidStr);
                            update.setLong(3, now);
                            update.setBoolean(4, reporterAlreadyNotified);
                            update.setString(5, record.id());
                            update.addBatch();
                            resolved.add(record.withClosed(ReportStatus.RESOLVED, staffUuid, staffName,
                                    now, reporterAlreadyNotified));
                        }
                        update.executeBatch();
                    }
                }

                conn.commit();
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            } finally {
                conn.setAutoCommit(previousAutoCommit);
            }
        } catch (SQLException e) {
            logSqlError("Could not auto-resolve claimed reports in MySQL", e);
            return List.of();
        }
        return resolved;
    }

    @Override
    public boolean markReporterNotified(String reportId) {
        if (reportId == null || reportId.isBlank()) {
            return false;
        }
        String sql = "UPDATE MaxStaff_reports SET reporter_notified = TRUE WHERE id = ? AND reporter_notified = FALSE";
        try (Connection conn = connectionSupplier.get();
                PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, reportId);
            return ps.executeUpdate() > 0;
        } catch (SQLException e) {
            logSqlError("Could not mark reporter notified in MySQL", e);
            return false;
        }
    }

    @Override
    public List<ReportRecord> consumePendingReporterNotifications(UUID reporterUuid) {
        if (reporterUuid == null) {
            return List.of();
        }
        List<ReportRecord> pending = new ArrayList<>();
        try (Connection conn = connectionSupplier.get()) {
            boolean previousAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try {
                String selectSql = "SELECT " + SELECT_COLUMNS
                        + " FROM MaxStaff_reports WHERE reporter_uuid = ? AND reporter_notified = FALSE "
                        + "AND status IN ('RESOLVED', 'REJECTED') "
                        + "ORDER BY resolved_at ASC, sequential_index ASC FOR UPDATE";
                try (PreparedStatement ps = conn.prepareStatement(selectSql)) {
                    ps.setString(1, reporterUuid.toString());
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            pending.add(mapRow(rs).withReporterNotified(true));
                        }
                    }
                }

                if (!pending.isEmpty()) {
                    String updateSql = "UPDATE MaxStaff_reports SET reporter_notified = TRUE WHERE id = ?";
                    try (PreparedStatement update = conn.prepareStatement(updateSql)) {
                        for (ReportRecord record : pending) {
                            update.setString(1, record.id());
                            update.addBatch();
                        }
                        update.executeBatch();
                    }
                }

                conn.commit();
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            } finally {
                conn.setAutoCommit(previousAutoCommit);
            }
        } catch (SQLException e) {
            logSqlError("Could not consume pending reporter notifications in MySQL", e);
            return List.of();
        }
        return pending;
    }

    @Override
    public boolean deleteReport(String reportId) {
        if (reportId == null || reportId.isBlank()) {
            return false;
        }
        String sql = "DELETE FROM MaxStaff_reports WHERE id = ?";
        try (Connection conn = connectionSupplier.get();
                PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, reportId);
            return ps.executeUpdate() > 0;
        } catch (SQLException e) {
            logSqlError("Could not delete report in MySQL", e);
            return false;
        }
    }

    @Override
    public int purgeClosedReports() {
        String sql = "DELETE FROM MaxStaff_reports WHERE status IN ('RESOLVED', 'REJECTED')";
        try (Connection conn = connectionSupplier.get();
                PreparedStatement ps = conn.prepareStatement(sql)) {
            return ps.executeUpdate();
        } catch (SQLException e) {
            logSqlError("Could not purge closed reports in MySQL", e);
            return 0;
        }
    }

    @Override
    public int cleanupClosedReportsOlderThan(long cutoffEpochMillis) {
        String sql = "DELETE FROM MaxStaff_reports WHERE status IN ('RESOLVED', 'REJECTED') "
                + "AND CASE WHEN resolved_at > 0 THEN resolved_at ELSE created_at END < ?";
        try (Connection conn = connectionSupplier.get();
                PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, cutoffEpochMillis);
            return ps.executeUpdate();
        } catch (SQLException e) {
            logSqlError("Could not clean up expired closed reports in MySQL", e);
            return 0;
        }
    }

    @Override
    public ReportCounts getCounts() {
        String sql = "SELECT "
                + "SUM(CASE WHEN status = 'OPEN' THEN 1 ELSE 0 END) AS open_count, "
                + "SUM(CASE WHEN status = 'CLAIMED' THEN 1 ELSE 0 END) AS claimed_count, "
                + "SUM(CASE WHEN status IN ('RESOLVED', 'REJECTED') THEN 1 ELSE 0 END) AS closed_count, "
                + "COUNT(*) AS total_count "
                + "FROM MaxStaff_reports";
        try (Connection conn = connectionSupplier.get();
                PreparedStatement ps = conn.prepareStatement(sql);
                ResultSet rs = ps.executeQuery()) {
            if (rs.next()) {
                return new ReportCounts(
                        rs.getInt("open_count"),
                        rs.getInt("claimed_count"),
                        rs.getInt("closed_count"),
                        rs.getInt("total_count"));
            }
        } catch (SQLException e) {
            logSqlError("Could not query report counts from MySQL", e);
        }
        return ReportCounts.EMPTY;
    }

    @Override
    public void flush() {
        // MySQL writes immediately per operation.
    }

    private Optional<ReportRecord> findById(Connection conn, String reportId) throws SQLException {
        String sql = "SELECT " + SELECT_COLUMNS + " FROM MaxStaff_reports WHERE id = ? LIMIT 1";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, reportId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return Optional.of(mapRow(rs));
                }
            }
        }
        return Optional.empty();
    }

    private ReportRecord mapRow(ResultSet rs) throws SQLException {
        long createdAt = rs.getLong("created_at");
        String timestamp = rs.getString("timestamp_label");
        if (timestamp == null || timestamp.isBlank()) {
            timestamp = formatTimestamp(createdAt);
        }
        return new ReportRecord(
                rs.getString("id"),
                rs.getLong("sequential_index"),
                rs.getString("reporter_name"),
                parseUuid(rs.getString("reporter_uuid")),
                rs.getString("target_name"),
                parseUuid(rs.getString("target_uuid")),
                rs.getString("reason"),
                rs.getString("world"),
                rs.getInt("x"),
                rs.getInt("y"),
                rs.getInt("z"),
                rs.getString("server_id"),
                createdAt,
                timestamp,
                ReportStatus.fromString(rs.getString("status")),
                rs.getString("claimed_by_name"),
                parseUuid(rs.getString("claimed_by_uuid")),
                rs.getLong("claimed_at"),
                rs.getString("handled_by_name"),
                parseUuid(rs.getString("handled_by_uuid")),
                rs.getLong("resolved_at"),
                rs.getBoolean("reporter_notified"));
    }

    private void logSqlError(String message, SQLException e) {
        if (logger != null) {
            logger.log(Level.WARNING, message + ": " + e.getMessage(), e);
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
