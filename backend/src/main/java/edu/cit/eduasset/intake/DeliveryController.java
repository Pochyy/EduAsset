package edu.cit.eduasset.intake;

import edu.cit.eduasset.common.AuthenticatedUser;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** SDD {@code GET /deliveries} (FR-4.01), plus {@code POST /deliveries} to record a new DR or PO. */
@RestController
@RequestMapping("/deliveries")
public class DeliveryController {

    private final DeliveryService deliveries;

    DeliveryController(DeliveryService deliveries) {
        this.deliveries = deliveries;
    }

    @GetMapping
    @PreAuthorize("hasRole('CENTRAL_CUSTODIAN')")
    public List<DeliveryRecordDto> list(@RequestParam(required = false) String type) {
        return deliveries.list(type);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('CENTRAL_CUSTODIAN')")
    public DeliveryRecordDto create(@Valid @RequestBody NewDeliveryRequest body,
                                    @AuthenticationPrincipal AuthenticatedUser actor) {
        return deliveries.create(body, actor);
    }
}
