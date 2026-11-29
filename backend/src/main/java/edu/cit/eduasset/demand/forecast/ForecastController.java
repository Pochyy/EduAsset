package edu.cit.eduasset.demand.forecast;

import edu.cit.eduasset.common.AuthenticatedUser;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** API-CONTRACT §5 forecast and reorder-alert endpoints. */
@RestController
public class ForecastController {

    private final ForecastService service;

    ForecastController(ForecastService service) {
        this.service = service;
    }

    /** Any authenticated user may read a forecast; the lab dashboards show it too. */
    @GetMapping("/items/{itemId}/forecast")
    public ResponseEntity<ForecastDto> forecast(@PathVariable String itemId) {
        return ResponseEntity.ok(service.forecastFor(itemId));
    }

    @PutMapping("/items/{itemId}/forecast-settings")
    @PreAuthorize("hasRole('CENTRAL_CUSTODIAN')")
    public ResponseEntity<ForecastDto> forecastSettings(
            @PathVariable String itemId,
            @Valid @RequestBody ForecastSettingsRequest body,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return ResponseEntity.ok(service.updateForecastSettings(
                itemId, body.leadTimeDays(), body.safetyBufferDays(), actor));
    }

    @GetMapping("/reorder-alerts")
    @PreAuthorize("hasRole('CENTRAL_CUSTODIAN')")
    public ResponseEntity<List<ForecastDto>> reorderAlerts(
            @RequestParam(required = false) String tab) {
        return ResponseEntity.ok(service.reorderAlerts(tab));
    }

    @PostMapping("/reorder-alerts/recalculate")
    @PreAuthorize("hasRole('CENTRAL_CUSTODIAN')")
    public ResponseEntity<List<ForecastDto>> recalculate(
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return ResponseEntity.ok(service.recalculate(actor));
    }
}
