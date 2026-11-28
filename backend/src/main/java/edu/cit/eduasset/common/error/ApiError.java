package edu.cit.eduasset.common.error;

import com.fasterxml.jackson.annotation.JsonAnyGetter;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * The single error shape from API-CONTRACT §1. Endpoint-specific fields (e.g. {@code "match": false}
 * on a turnover scan mismatch) are flattened into the same JSON object.
 */
@JsonInclude(JsonInclude.Include.NON_EMPTY)
@JsonPropertyOrder({"timestamp", "status", "code", "message", "fieldErrors"})
public final class ApiError {

    private final OffsetDateTime timestamp;
    private final int status;
    private final String code;
    private final String message;
    private final List<FieldError> fieldErrors;
    private final Map<String, Object> extra;

    public ApiError(OffsetDateTime timestamp, int status, String code, String message,
                    List<FieldError> fieldErrors, Map<String, Object> extra) {
        this.timestamp = timestamp;
        this.status = status;
        this.code = code;
        this.message = message;
        this.fieldErrors = fieldErrors == null ? List.of() : List.copyOf(fieldErrors);
        this.extra = extra == null ? Map.of() : Map.copyOf(extra);
    }

    public OffsetDateTime getTimestamp() {
        return timestamp;
    }

    public int getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }

    public String getMessage() {
        return message;
    }

    public List<FieldError> getFieldErrors() {
        return fieldErrors;
    }

    @JsonAnyGetter
    public Map<String, Object> getExtra() {
        return extra;
    }

    public record FieldError(String field, String message) {
    }
}
