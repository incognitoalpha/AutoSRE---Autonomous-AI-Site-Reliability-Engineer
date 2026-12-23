package com.autosre.recommendation.gate;

import java.util.UUID;

/**
 * Shared Redis key layout for asynchronous approval plans, their deadlines,
 * and veto flags.
 *
 * <p>Bounded context: {@code recommendation-service}</p>
 */
final class AsyncApprovalKeys {

    private static final String PREFIX = "autosre:pending:async:";

    private AsyncApprovalKeys() {
        // Utility class, no instantiation
    }

    static String pendingKey(UUID planId) {
        return PREFIX + planId;
    }

    static String vetoKey(UUID planId) {
        return PREFIX + "veto:" + planId;
    }

    static String deadlineKey(UUID planId) {
        return PREFIX + "deadline:" + planId;
    }

    static UUID parsePendingKey(String key) {
        if (key == null || !key.startsWith(PREFIX)) {
            return null;
        }
        String suffix = key.substring(PREFIX.length());
        if (suffix.startsWith("veto:") || suffix.startsWith("deadline:")) {
            return null;
        }
        try {
            return UUID.fromString(suffix);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
