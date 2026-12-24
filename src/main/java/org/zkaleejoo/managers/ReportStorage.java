package org.zkaleejoo.managers;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ReportStorage {

    enum ActionStatus {
        SUCCESS,
        NOT_FOUND,
        ALREADY_CLAIMED,
        ALREADY_CLOSED,
        NOT_CLAIMED,
        CLAIMED_BY_OTHER,
        SELF_REPORT_RESTRICTED,
        STORAGE_ERROR
    }

    record ActionResult(ActionStatus status, ReportRecord report, String conflictStaffName) {
        public static ActionResult success(ReportRecord report) {
            return new ActionResult(ActionStatus.SUCCESS, report, null);
        }

        public static ActionResult failure(ActionStatus status, ReportRecord report, String conflictStaffName) {
            return new ActionResult(status, report, conflictStaffName);
        }

        public static ActionResult failure(ActionStatus status) {
            return new ActionResult(status, null, null);
        }

        public boolean isSuccess() {
            return status == ActionStatus.SUCCESS;
        }
    }

    record ReportCounts(int open, int claimed, int closed, int total) {
        public static final ReportCounts EMPTY = new ReportCounts(0, 0, 0, 0);
    }

    ReportRecord createReport(String reporterName, UUID reporterUuid, String targetName, UUID targetUuid,
            String reason, String world, int x, int y, int z, String serverId);

    Optional<ReportRecord> findById(String reportId);

    Optional<ReportRecord> findBySequence(long sequence);

    List<ReportRecord> findAll();

    ActionResult claimReport(String reportId, UUID staffUuid, String staffName, boolean override);

    ActionResult unclaimReport(String reportId, UUID staffUuid, String staffName, boolean override);

    ActionResult closeReport(String reportId, ReportStatus newStatus, UUID staffUuid, String staffName,
            boolean override, boolean reporterAlreadyNotified);

    List<ReportRecord> resolveClaimedReportsForTarget(UUID staffUuid, String staffName,
            String targetName, UUID targetUuid, boolean reporterAlreadyNotified);

    boolean markReporterNotified(String reportId);

    List<ReportRecord> consumePendingReporterNotifications(UUID reporterUuid);

    boolean deleteReport(String reportId);

    int purgeClosedReports();

    int cleanupClosedReportsOlderThan(long cutoffEpochMillis);

    ReportCounts getCounts();

    void flush();
}
