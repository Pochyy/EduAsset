package edu.cit.eduasset.common;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import edu.cit.eduasset.common.error.ApiError;
import edu.cit.eduasset.common.error.ApiException;
import java.util.List;
import java.util.function.Function;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

/**
 * The envelope every paged list endpoint returns (API-CONTRACT §1 "List endpoints support
 * {@code page}, {@code size}, {@code q}, and the filters named per endpoint"):
 *
 * <pre>
 * { "content": [ … ], "page": 0, "size": 20, "totalElements": 6, "totalPages": 1 }
 * </pre>
 *
 * <p>Spring Data's own {@code Page} serialisation is deliberately not exposed: its JSON carries
 * {@code pageable}, {@code sort} and {@code numberOfElements} fields that are implementation
 * detail, and its shape has changed between Spring Data versions. This record is the contract.
 *
 * <p>{@code page} is zero-based. {@code totalPages} is 0 for an empty result, so a client can test
 * {@code page + 1 < totalPages} to know whether more remains.
 */
@JsonPropertyOrder({"content", "page", "size", "totalElements", "totalPages"})
public record PageResponse<T>(List<T> content, int page, int size, long totalElements, int totalPages) {

    /** Default page size when the caller names none. */
    public static final int DEFAULT_SIZE = 20;

    /** Largest page a caller may ask for; a bigger {@code size} is clamped, not rejected. */
    public static final int MAX_SIZE = 100;

    public PageResponse {
        content = content == null ? List.of() : List.copyOf(content);
    }

    /** Wraps a Spring Data page as it stands. */
    public static <T> PageResponse<T> of(Page<T> page) {
        return new PageResponse<>(page.getContent(), page.getNumber(), page.getSize(),
                page.getTotalElements(), page.getTotalPages());
    }

    /** Wraps a Spring Data page of entities, mapping each row to its DTO. */
    public static <E, T> PageResponse<T> of(Page<E> page, Function<E, T> mapper) {
        return of(page.map(mapper));
    }

    /**
     * Validates the {@code page} and {@code size} query parameters and builds the {@link Pageable}.
     *
     * <p>A negative {@code page} or a {@code size} below 1 is a caller error and returns the §1
     * validation shape. A {@code size} above {@link #MAX_SIZE} is clamped instead: asking for more
     * rows than the server will serve is not a mistake worth failing a request over, and the
     * response reports the size actually used.
     *
     * @param page zero-based page index, or null for the first page
     * @param size rows per page, or null for {@link #DEFAULT_SIZE}
     * @param sort the ordering to apply
     */
    public static Pageable pageable(Integer page, Integer size, Sort sort) {
        int pageIndex = page == null ? 0 : page;
        int pageSize = size == null ? DEFAULT_SIZE : size;
        if (pageIndex < 0) {
            throw ApiException.validation("Request validation failed.",
                    List.of(new ApiError.FieldError("page", "Must be 0 or greater.")));
        }
        if (pageSize < 1) {
            throw ApiException.validation("Request validation failed.",
                    List.of(new ApiError.FieldError("size", "Must be 1 or greater.")));
        }
        return PageRequest.of(pageIndex, Math.min(pageSize, MAX_SIZE), sort);
    }
}
