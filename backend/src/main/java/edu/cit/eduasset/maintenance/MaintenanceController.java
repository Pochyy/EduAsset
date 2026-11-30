package edu.cit.eduasset.maintenance;

import edu.cit.eduasset.common.AuthenticatedUser;
import edu.cit.eduasset.common.PageResponse;
import edu.cit.eduasset.common.enums.Role;
import edu.cit.eduasset.common.enums.WorkOrderStatus;
import edu.cit.eduasset.common.error.ApiError;
import edu.cit.eduasset.common.error.ApiException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * API-CONTRACT section 7: {@code POST /incidents} and {@code GET /work-orders}.
 *
 * <p>{@code GET /work-orders} is lab-scoped for lab users: they see the work orders for units in
 * their own lab, the same rule {@code GET /labs/{labId}/inventory} applies. The custodian sees
 * every lab's.
 *
 * <p>{@code status} takes one or more {@link WorkOrderStatus} tokens, comma-separated or repeated,
 * so the Work Orders screen's Open tab can ask for
 * {@code TICKET_DISPATCHED,QUOTE_RECEIVED,AWAITING_DECISION} in one call.
 */
@RestController
public class MaintenanceController {

    private final IncidentService incidents;
    private final WorkOrderQuery workOrders;

    MaintenanceController(IncidentService incidents, WorkOrderQuery workOrders) {
        this.incidents = incidents;
        this.workOrders = workOrders;
    }

    @PostMapping(path = "/incidents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAnyRole('LAB_ASSISTANT', 'LAB_MANAGER')")
    @ResponseStatus(HttpStatus.CREATED)
    public IncidentDto report(
            @RequestParam(required = false) String assetId,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) Boolean recurring,
            @RequestParam(required = false) String description,
            @RequestPart(name = "photo", required = false) MultipartFile photo,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return incidents.report(assetId, type, recurring, description, photo, actor);
    }

    @GetMapping("/work-orders")
    @PreAuthorize("hasAnyRole('LAB_ASSISTANT', 'LAB_MANAGER', 'CENTRAL_CUSTODIAN')")
    @Transactional(readOnly = true)
    public PageResponse<WorkOrderDto> list(
            @RequestParam(required = false) List<String> status,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        Set<WorkOrderStatus> statuses = parseStatuses(status);
        Pageable pageable = PageResponse.pageable(page, size, Sort.by("reportedAt").descending());
        boolean allLabs = actor.role() == Role.CENTRAL_CUSTODIAN;
        String labId = allLabs ? null : actor.labId();
        if (!allLabs && labId == null) {
            // Fail closed: a lab account with no lab must never fall through to "every lab".
            return new PageResponse<>(List.of(), pageable.getPageNumber(), pageable.getPageSize(), 0, 0);
        }

        WorkOrderQuery.Filter filter = new WorkOrderQuery.Filter(statuses, labId);
        long total = workOrders.count(filter);
        List<WorkOrderDto> rows = total == 0
                ? List.of()
                : workOrders.page(filter, (int) pageable.getOffset(), pageable.getPageSize());
        int totalPages = (int) ((total + pageable.getPageSize() - 1) / pageable.getPageSize());
        return new PageResponse<>(rows, pageable.getPageNumber(), pageable.getPageSize(), total, totalPages);
    }

    private static Set<WorkOrderStatus> parseStatuses(List<String> raw) {
        Set<WorkOrderStatus> statuses = EnumSet.noneOf(WorkOrderStatus.class);
        if (raw == null) {
            return statuses;
        }
        List<String> bad = new ArrayList<>();
        for (String entry : raw) {
            for (String token : entry.split(",")) {
                String t = token.trim();
                if (t.isEmpty()) {
                    continue;
                }
                try {
                    statuses.add(WorkOrderStatus.valueOf(t.toUpperCase(Locale.ROOT)));
                } catch (IllegalArgumentException ex) {
                    bad.add(t);
                }
            }
        }
        if (!bad.isEmpty()) {
            throw ApiException.validation("Request validation failed.", List.of(new ApiError.FieldError(
                    "status", "Unknown status " + String.join(", ", bad) + ". Must be one of "
                            + String.join(", ", EnumSet.allOf(WorkOrderStatus.class).stream().map(Enum::name).toList())
                            + ".")));
        }
        return statuses;
    }
}
