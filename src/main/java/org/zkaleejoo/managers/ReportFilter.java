package org.zkaleejoo.managers;

import java.util.Locale;
import java.util.UUID;

public enum ReportFilter {
    OPEN,
    CLAIMED,
    MINE,
    CLOSED,
    ALL;

    public boolean matches(ReportRecord record, UUID viewerUuid) {
        if (record == null) {
            return false;
        }
        return switch (this) {
            case OPEN -> record.status() == ReportStatus.OPEN;
            case CLAIMED -> record.status() == ReportStatus.CLAIMED;
            case MINE -> record.status() == ReportStatus.CLAIMED
                    && viewerUuid != null
                    && viewerUuid.equals(record.claimedByUuid());
            case CLOSED -> record.status().isClosed();
            case ALL -> true;
        };
    }

    public static ReportFilter fromString(String raw) {
        if (raw == null || raw.isBlank()) {
            return OPEN;
        }
        try {
            return ReportFilter.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            return OPEN;
        }
    }
}
