package edu.cit.eduasset.demand.policy;

import edu.cit.eduasset.common.AuditLogService;
import edu.cit.eduasset.common.CurrentUser;
import edu.cit.eduasset.common.error.ApiError;
import edu.cit.eduasset.common.error.ApiException;
import edu.cit.eduasset.common.error.ErrorCode;
import edu.cit.eduasset.common.time.AppClock;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PolicyService {

    private final PolicyRepository repo;
    private final AuditLogService audit;
    private final AppClock clock;

    private final edu.cit.eduasset.demand.forecast.ForecastCache forecastCache;

    PolicyService(PolicyRepository repo, AuditLogService audit, AppClock clock,
                  edu.cit.eduasset.demand.forecast.ForecastCache forecastCache) {
        this.forecastCache = forecastCache;
        this.repo = repo;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public PolicyDto current() {
        return entity().toDto();
    }

    @Transactional
    public PolicyDto update(PolicyDto incoming, CurrentUser actor) {
        validate(incoming);
        PolicyEntity row = entity();
        PolicyDto before = row.toDto();
        row.apply(incoming, actor.userId(), clock.now());
        repo.save(row);
        // Window lengths and thresholds change the forecast.
        forecastCache.invalidate();

        // Every policy change is audited with the actor and timestamp (contract §5).
        audit.record(actor, "POLICY_UPDATED", "POLICY", "policy_settings",
                describeChange(before, incoming));
        return row.toDto();
    }

    PolicyEntity entity() {
        return repo.findById(PolicyEntity.SINGLETON_ID)
                .orElseThrow(() -> new ApiException(HttpStatus.INTERNAL_SERVER_ERROR,
                        ErrorCode.INTERNAL_ERROR, "Policy settings row is missing."));
    }

    private static void validate(PolicyDto p) {
        if (p.varianceNormalPct().compareTo(p.varianceLockPct()) >= 0) {
            throw ApiException.validation("Request validation failed.",
                    List.of(new ApiError.FieldError("varianceNormalPct",
                            "Must be less than varianceLockPct.")));
        }
    }

    private static String describeChange(PolicyDto before, PolicyDto after) {
        StringBuilder sb = new StringBuilder();
        appendIfChanged(sb, "varianceNormalPct", before.varianceNormalPct(), after.varianceNormalPct());
        appendIfChanged(sb, "varianceLockPct", before.varianceLockPct(), after.varianceLockPct());
        appendIfChanged(sb, "forecastWindowDays", before.forecastWindowDays(), after.forecastWindowDays());
        appendIfChanged(sb, "lowVolumeWindowDays", before.lowVolumeWindowDays(), after.lowVolumeWindowDays());
        appendIfChanged(sb, "lowVolumeIssueThreshold", before.lowVolumeIssueThreshold(), after.lowVolumeIssueThreshold());
        appendIfChanged(sb, "berThresholdPct", before.berThresholdPct(), after.berThresholdPct());
        appendIfChanged(sb, "dormantDays", before.dormantDays(), after.dormantDays());
        appendIfChanged(sb, "lotUnitCostCutoff", before.lotUnitCostCutoff(), after.lotUnitCostCutoff());
        if (after.aiMonthlyCap() != null) {
            appendIfChanged(sb, "aiMonthlyCap", before.aiMonthlyCap(), after.aiMonthlyCap());
        }
        return sb.isEmpty() ? "No effective change." : sb.toString();
    }

    private static void appendIfChanged(StringBuilder sb, String field, Object before, Object after) {
        if (before == null ? after == null : before.toString().equals(String.valueOf(after))) {
            return;
        }
        if (!sb.isEmpty()) {
            sb.append("; ");
        }
        sb.append(field).append(": ").append(before).append(" -> ").append(after);
    }
}
