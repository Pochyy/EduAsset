package edu.cit.eduasset.demand.forecast;

import edu.cit.eduasset.common.AuditLogService;
import edu.cit.eduasset.common.CurrentUser;
import edu.cit.eduasset.common.enums.ForecastStatus;
import edu.cit.eduasset.common.error.ApiException;
import edu.cit.eduasset.common.error.ErrorCode;
import edu.cit.eduasset.common.time.AppClock;
import edu.cit.eduasset.demand.ItemEntity;
import edu.cit.eduasset.demand.ItemRepository;
import edu.cit.eduasset.demand.policy.PolicyDto;
import edu.cit.eduasset.demand.policy.PolicyService;
import edu.cit.eduasset.demand.requisition.PrSnapshot;
import edu.cit.eduasset.demand.requisition.PurchaseRequisitionService;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Gathers the issuance windows for every item, runs {@link ForecastCalculator}, and persists the
 * result to {@code item_forecasts} (API-CONTRACT §5).
 *
 * <p>Stock is derived at computation time from real inventory rather than read from
 * {@code items.forecast_stock}: that column is a denormalised mirror which only the lot flows
 * maintain, so deriving it is the only way the numbers stay true for unit-tracked items. Each
 * recompute writes the derived value back, so the mirror converges and cannot drift.
 */
@Service
public class ForecastService {

    private final ItemRepository items;
    private final ItemForecastRepository forecasts;
    private final DemandQueryRepository queries;
    private final ForecastCalculator calculator;
    private final PolicyService policyService;
    private final PurchaseRequisitionService requisitions;
    private final AuditLogService audit;
    private final AppClock clock;
    private final ForecastCache cache;

    ForecastService(ItemRepository items, ItemForecastRepository forecasts,
                    DemandQueryRepository queries, ForecastCalculator calculator,
                    PolicyService policyService, PurchaseRequisitionService requisitions,
                    AuditLogService audit, AppClock clock, ForecastCache cache) {
        this.items = items;
        this.forecasts = forecasts;
        this.queries = queries;
        this.calculator = calculator;
        this.policyService = policyService;
        this.requisitions = requisitions;
        this.audit = audit;
        this.clock = clock;
        this.cache = cache;
    }

    // -------------------------------------------------------------------------
    // Reads
    // -------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public ForecastDto forecastFor(String itemId) {
        if (!items.existsById(itemId)) {
            throw ApiException.notFound("Item", itemId);
        }
        return currentRows().stream()
                .filter(f -> f.itemId().equals(itemId))
                .findFirst()
                .orElseThrow(() -> ApiException.notFound("Item", itemId));
    }

    /**
     * The reorder-alerts list (API-CONTRACT §5), with {@code purchaseRequisitionId} filled in where
     * an open purchase requisition exists. Reads only: it reports the requisitions the last
     * recalculation or nightly refresh drafted, and raises none of its own.
     *
     * @param tab {@code ALL}, {@code ALERT} or {@code OK}; null or blank means ALL
     */
    @Transactional(readOnly = true)
    public List<ForecastDto> reorderAlerts(String tab) {
        List<ForecastDto> out = new ArrayList<>();
        for (ForecastDto row : currentRows()) {
            if (matchesTab(row.status(), tab)) {
                out.add(row);
            }
        }
        return out;
    }

    private static boolean matchesTab(ForecastStatus status, String tab) {
        if (tab == null || tab.isBlank() || "ALL".equalsIgnoreCase(tab)) {
            return true;
        }
        if ("ALERT".equalsIgnoreCase(tab)) {
            return status == ForecastStatus.ALERT_PR_DRAFTED;
        }
        if ("OK".equalsIgnoreCase(tab)) {
            // NO_RECENT_USE items are not alerting, so they belong on the OK tab.
            return status == ForecastStatus.OK || status == ForecastStatus.NO_RECENT_USE;
        }
        throw ApiException.badRequest(ErrorCode.BAD_REQUEST, "tab must be ALL, ALERT or OK.");
    }

    // -------------------------------------------------------------------------
    // Writes
    // -------------------------------------------------------------------------

    /**
     * The dashboard's Recalculate action. Audited, and one of only two places that drafts or closes
     * a purchase requisition (the other being the nightly refresh).
     */
    @Transactional
    public List<ForecastDto> recalculate(CurrentUser actor) {
        cache.invalidate();
        List<ForecastDto> rows = recomputeAll(true);
        audit.record(actor, "FORECAST_RECALCULATED", "ITEM", "*", summary(rows));
        return rows;
    }

    /** The nightly refresh. Audited as the system actor. */
    @Transactional
    public List<ForecastDto> recalculateAsSystem() {
        cache.invalidate();
        List<ForecastDto> rows = recomputeAll(true);
        audit.recordSystem("FORECAST_REFRESHED", "ITEM", "*", summary(rows));
        return rows;
    }

    @Transactional
    public ForecastDto updateForecastSettings(String itemId, int leadTimeDays, int safetyBufferDays,
                                              CurrentUser actor) {
        ItemEntity item = items.findById(itemId)
                .orElseThrow(() -> ApiException.notFound("Item", itemId));

        int oldLead = item.getLeadTimeDays();
        int oldBuffer = item.getSafetyBufferDays();
        item.setLeadTimeDays(leadTimeDays);
        item.setSafetyBufferDays(safetyBufferDays);
        item.setUpdatedAt(clock.now());
        items.save(item);
        cache.invalidate();

        audit.record(actor, "FORECAST_SETTINGS_UPDATED", "ITEM", itemId,
                "leadTimeDays: " + oldLead + " -> " + leadTimeDays
                        + "; safetyBufferDays: " + oldBuffer + " -> " + safetyBufferDays);

        return forecastFor(itemId);
    }

    private static String summary(List<ForecastDto> rows) {
        long alerting = rows.stream()
                .filter(r -> r.status() == ForecastStatus.ALERT_PR_DRAFTED)
                .count();
        return rows.size() + " item forecasts recomputed; " + alerting + " alerting.";
    }

    // -------------------------------------------------------------------------
    // The computation
    // -------------------------------------------------------------------------

    /**
     * Recomputes and stores the forecast for every item.
     *
     * <p>Window counts are fetched in a handful of grouped queries rather than per item, so cost
     * does not grow with the catalogue size.
     *
     * @param draftRequisitions true to also draft or close each item's purchase requisition for its
     *     new status. Only {@link #recalculate} and {@link #recalculateAsSystem} pass true: a read
     *     refreshes the numbers it reports, but raising a procurement document is a deliberate act,
     *     never a side effect of someone opening a dashboard.
     */
    /**
     * The rows a read reports: computed in memory without writing anything, and shared through
     * {@link ForecastCache} (NFR-P1). Only {@link #recalculate} and the nightly refresh persist.
     */
    private List<ForecastDto> currentRows() {
        return cache.get(() -> recomputeAll(false));
    }

    private List<ForecastDto> recomputeAll(boolean draftRequisitions) {
        PolicyDto policy = policyService.current();
        OffsetDateTime now = clock.now();

        List<ItemEntity> all = items.findAllByOrderByItemIdAsc();
        Map<String, String> openPrs = draftRequisitions
                ? Map.of()
                : requisitions.openPrNumbersByItem();

        Map<String, Integer> stock = queries.stockByItem();
        Map<String, Integer> shortWindow = queries.issuedBetween(
                now.minusDays(policy.forecastWindowDays()), now);
        Map<String, Integer> longWindow = queries.issuedBetween(
                now.minusDays(policy.lowVolumeWindowDays()), now);
        Map<Integer, Map<String, Integer>> seasonalByTrigger = seasonalIssues(all, now);

        List<ForecastDto> out = new ArrayList<>(all.size());
        for (ItemEntity item : all) {
            String id = item.getItemId();
            int onHand = stock.getOrDefault(id, 0);
            int triggerDays = item.getLeadTimeDays() + item.getSafetyBufferDays();

            int seasonal = seasonalByTrigger
                    .getOrDefault(triggerDays, Map.of())
                    .getOrDefault(id, 0);

            ForecastOutcome outcome = calculator.compute(new ForecastInputs(
                    onHand,
                    shortWindow.getOrDefault(id, 0),
                    longWindow.getOrDefault(id, 0),
                    seasonal,
                    item.getLeadTimeDays(),
                    item.getSafetyBufferDays(),
                    policy.forecastWindowDays(),
                    policy.lowVolumeWindowDays(),
                    policy.lowVolumeIssueThreshold()));

            // Persist only on a recalculation or the nightly refresh; a read writes nothing.
            if (draftRequisitions) {
                ItemForecastEntity row = forecasts.findById(id)
                        .orElseGet(() -> new ItemForecastEntity(id));
                row.apply(outcome, now);
                forecasts.save(row);
            }

            // Draft, keep or close this item's purchase requisition for the new status (§5);
            // on a read, just report the requisition that is already open.
            String prNumber = draftRequisitions
                    ? requisitions.reconcile(new PrSnapshot(
                            id, item.getName(), item.getUnit(), outcome.stock(),
                            outcome.brWindow(), outcome.brSeason(), outcome.burnRate(),
                            outcome.basis(), outcome.daysToDepletion(), outcome.triggerDays(),
                            outcome.status(), outcome.projectedDemand()))
                    : openPrs.get(id);

            // Keep the denormalised mirror in step with observed inventory (on writes only).
            if (draftRequisitions && item.getForecastStock() != onHand) {
                item.setForecastStock(onHand);
                item.setUpdatedAt(now);
                items.save(item);
            }

            out.add(new ForecastDto(
                    id, item.getName(), outcome.stock(),
                    outcome.brWindow(), outcome.brSeason(), outcome.burnRate(),
                    outcome.windowDays(), outcome.basis(), outcome.daysToDepletion(),
                    item.getLeadTimeDays(), item.getSafetyBufferDays(), outcome.triggerDays(),
                    outcome.status(), outcome.projectedDemand(), prNumber));
        }
        return out;
    }

    /**
     * Last-term issuance counts, keyed by {@code triggerDays} then item.
     *
     * <p>The contract's seasonal window is "last-term issues in the same weeks", divided by the
     * item's own {@code leadTimeDays + safetyBufferDays}. So the window ends at the same
     * week-of-term position as today and is as wide as that item's trigger:
     *
     * <pre>
     * daysIntoTerm  = today - currentTerm.startsOn
     * seasonalEnd   = previousTerm.startsOn + daysIntoTerm
     * seasonalStart = seasonalEnd - triggerDays
     * </pre>
     *
     * <p>Items are grouped by trigger so this costs one query per distinct trigger value (two, for
     * the current catalogue) rather than one per item. With no earlier term the result is empty and
     * every BR_season is zero.
     */
    private Map<Integer, Map<String, Integer>> seasonalIssues(List<ItemEntity> all,
                                                              OffsetDateTime now) {
        LocalDate currentStart = queries.currentTermStart();
        LocalDate previousStart = queries.previousTermStart(currentStart);
        if (currentStart == null || previousStart == null) {
            return Map.of();
        }

        long daysIntoTerm = ChronoUnit.DAYS.between(currentStart, clock.today());
        OffsetDateTime seasonalEnd = previousStart.plusDays(daysIntoTerm)
                .atStartOfDay()
                .atOffset(now.getOffset());

        Map<Integer, Map<String, Integer>> byTrigger = new HashMap<>();
        for (ItemEntity item : all) {
            int triggerDays = item.getLeadTimeDays() + item.getSafetyBufferDays();
            if (triggerDays <= 0 || byTrigger.containsKey(triggerDays)) {
                continue;
            }
            byTrigger.put(triggerDays,
                    queries.issuedBetween(seasonalEnd.minusDays(triggerDays), seasonalEnd));
        }
        return byTrigger;
    }
}
