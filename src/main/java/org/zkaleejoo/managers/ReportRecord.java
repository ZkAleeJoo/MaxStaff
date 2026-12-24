package org.zkaleejoo.managers;

import java.util.UUID;

public record ReportRecord(
        String id,
        long sequentialIndex,
        String reporterName,
        UUID reporterUuid,
        String targetName,
        UUID targetUuid,
        String reason,
        String world,
        int x,
        int y,
        int z,
        String serverId,
        long createdAtEpochMillis,
        String timestamp,
        ReportStatus status,
        String claimedByName,
        UUID claimedByUuid,
        long claimedAtEpochMillis,
        String handledByName,
        UUID handledByUuid,
        long resolvedAtEpochMillis,
        boolean reporterNotified) {

    public ReportRecord withClaimed(UUID staffUuid, String staffName, long claimedAtMillis) {
        return new ReportRecord(
                id, sequentialIndex, reporterName, reporterUuid, targetName, targetUuid,
                reason, world, x, y, z, serverId, createdAtEpochMillis, timestamp,
                ReportStatus.CLAIMED, staffName, staffUuid, claimedAtMillis,
                handledByName, handledByUuid, resolvedAtEpochMillis, reporterNotified);
    }

    public ReportRecord withUnclaimed() {
        return new ReportRecord(
                id, sequentialIndex, reporterName, reporterUuid, targetName, targetUuid,
                reason, world, x, y, z, serverId, createdAtEpochMillis, timestamp,
                ReportStatus.OPEN, null, null, 0L,
                handledByName, handledByUuid, resolvedAtEpochMillis, reporterNotified);
    }

    public ReportRecord withClosed(ReportStatus closedStatus, UUID staffUuid, String staffName,
            long resolvedAtMillis, boolean notified) {
        return new ReportRecord(
                id, sequentialIndex, reporterName, reporterUuid, targetName, targetUuid,
                reason, world, x, y, z, serverId, createdAtEpochMillis, timestamp,
                closedStatus, claimedByName, claimedByUuid, claimedAtEpochMillis,
                staffName, staffUuid, resolvedAtMillis, notified);
    }

    public ReportRecord withReporterNotified(boolean notified) {
        return new ReportRecord(
                id, sequentialIndex, reporterName, reporterUuid, targetName, targetUuid,
                reason, world, x, y, z, serverId, createdAtEpochMillis, timestamp,
                status, claimedByName, claimedByUuid, claimedAtEpochMillis,
                handledByName, handledByUuid, resolvedAtEpochMillis, notified);
    }

    public boolean isClaimedBy(UUID staffUuid, String staffName) {
        if (status != ReportStatus.CLAIMED) {
            return false;
        }
        if (staffUuid != null && claimedByUuid != null) {
            return staffUuid.equals(claimedByUuid);
        }
        return staffName != null && claimedByName != null && staffName.equalsIgnoreCase(claimedByName);
    }

    public boolean isTarget(UUID playerUuid, String playerName) {
        if (playerUuid != null && targetUuid != null) {
            return playerUuid.equals(targetUuid);
        }
        return playerName != null && targetName != null && playerName.equalsIgnoreCase(targetName);
    }
}
