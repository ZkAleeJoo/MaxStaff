package org.zkaleejoo.managers;

import java.util.Locale;

public enum ReportStatus {
    OPEN,
    CLAIMED,
    RESOLVED,
    REJECTED;

    public boolean isClosed() {
        return this == RESOLVED || this == REJECTED;
    }

    public static ReportStatus fromString(String raw) {
        if (raw == null || raw.isBlank()) {
            return OPEN;
        }
        try {
            return ReportStatus.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            return OPEN;
        }
    }
}
