package edu.cit.eduasset.common.error;

import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;

/**
 * Throw from services to return the §1 error shape with a contract error code, e.g.
 * {@code throw ApiException.conflict(ErrorCode.INVALID_STATUS_TRANSITION, "RETURNED_EMPTY cannot move to IN_USE.")}.
 * {@code extra} carries endpoint-specific fields, e.g. {@code {"match": false}} for a scan mismatch.
 */
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String code;
    private final transient Map<String, Object> extra;
    private final transient List<ApiError.FieldError> fieldErrors;

    public ApiException(HttpStatus status, String code, String message, Map<String, Object> extra,
                        List<ApiError.FieldError> fieldErrors) {
        super(message);
        this.status = status;
        this.code = code;
        this.extra = extra == null ? Map.of() : Map.copyOf(extra);
        this.fieldErrors = fieldErrors == null ? List.of() : List.copyOf(fieldErrors);
    }

    public ApiException(HttpStatus status, String code, String message, Map<String, Object> extra) {
        this(status, code, message, extra, null);
    }

    public ApiException(HttpStatus status, String code, String message) {
        this(status, code, message, null, null);
    }

    /** A 400 carrying per-field messages, for cross-field rules the annotations cannot express. */
    public static ApiException validation(String message, List<ApiError.FieldError> fieldErrors) {
        return new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED, message,
                null, fieldErrors);
    }

    public static ApiException notFound(String what, String id) {
        return new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, what + " " + id + " was not found.");
    }

    public static ApiException conflict(String code, String message) {
        return new ApiException(HttpStatus.CONFLICT, code, message);
    }

    public static ApiException badRequest(String code, String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, code, message);
    }

    public static ApiException forbidden(String code, String message) {
        return new ApiException(HttpStatus.FORBIDDEN, code, message);
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }

    public Map<String, Object> extra() {
        return extra;
    }

    public List<ApiError.FieldError> fieldErrors() {
        return fieldErrors;
    }
}
