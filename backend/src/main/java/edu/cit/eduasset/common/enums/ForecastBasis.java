package edu.cit.eduasset.common.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * API-CONTRACT §5 forecast basis. The wire tokens start with digits, so the Java constants differ and
 * {@link #token()} is what goes over JSON and into the database.
 */
public enum ForecastBasis {
    DAYS_14("14_DAY"),
    DAYS_42_LOW_VOLUME("42_DAY_LOW_VOLUME"),
    LAST_TERM_SEASONAL("LAST_TERM_SEASONAL"),
    NO_RECENT_USE("NO_RECENT_USE");

    private final String token;

    ForecastBasis(String token) {
        this.token = token;
    }

    @JsonValue
    public String token() {
        return token;
    }

    @JsonCreator
    public static ForecastBasis fromToken(String token) {
        for (ForecastBasis b : values()) {
            if (b.token.equals(token)) {
                return b;
            }
        }
        throw new IllegalArgumentException("Unknown forecast basis: " + token);
    }
}
