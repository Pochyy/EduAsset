package edu.cit.eduasset.maintenance;

import edu.cit.eduasset.common.enums.HealthState;
import edu.cit.eduasset.common.enums.IncidentType;
import java.time.OffsetDateTime;

/**
 * The response to {@code POST /incidents} (API-CONTRACT section 7).
 *
 * @param workOrderId        the work order this incident belongs to, or null when it needed none
 * @param workOrderCreated   true when this report opened a new work order; false when it joined
 *                           one already open for the unit, or needed none
 * @param healthState        the unit's health after the report
 * @param photoUrl           a short-lived signed URL for the photo, or null if signing failed; the
 *                           incident is stored either way
 */
public record IncidentDto(
        String incidentId,
        String assetId,
        IncidentType type,
        boolean recurring,
        String description,
        String workOrderId,
        boolean workOrderCreated,
        HealthState healthState,
        String reportedBy,
        OffsetDateTime reportedAt,
        String photoUrl) {
}
