package com.autosre.agent.agent;

import java.util.Locale;

/**
 * Null-safe text helpers shared by specialist agents when evaluating
 * applicability rules and anomaly descriptions.
 *
 * <p>Bounded context: {@code ai-agent-service}</p>
 */
final class AgentTextUtils {

    private AgentTextUtils() {
        // Utility class, no instantiation
    }

    /**
     * Converts a possibly-null string to lower case using {@link Locale#ROOT}.
     *
     * @param value the input text
     * @return lower-cased text, or an empty string when null
     */
    static String lower(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT);
    }
}
