package edu.cit.eduasset.demand.requisition;

import edu.cit.eduasset.common.AuditLogService;
import edu.cit.eduasset.common.CurrentUser;
import edu.cit.eduasset.common.enums.PurchaseRequisitionStatus;
import edu.cit.eduasset.common.error.ApiException;
import edu.cit.eduasset.common.time.AppClock;
import edu.cit.eduasset.demand.ItemEntity;
import edu.cit.eduasset.demand.ItemRepository;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Drafts and closes Purchase Requisitions off the back of the forecast (API-CONTRACT §5:
 * "When status = NO_RECENT_USE ... no Purchase Requisition is generated").
 *
 * <p>{@link #reconcile} is called once per item from every forecast recompute, so it has to be
 * idempotent: an alerting item that already has an open PR must leave the database untouched and
 * write no audit entry, or pressing Recalculate would spray duplicate PRs and audit noise. The
 * one-open-PR-per-item rule is also a database invariant — the partial unique index
 * {@code ux_pr_open_item} in V1 — so a race between two concurrent recomputes is rejected by
 * Postgres rather than quietly creating a second PR.
 */
@Service
public class PurchaseRequisitionService {

    private final PurchaseRequisitionRepository requisitions;
    private final ItemRepository items;
    private final AuditLogService audit;
    private final CurrentUser currentUser;
    private final AppClock clock;
    private final String requestingUnit;

    PurchaseRequisitionService(PurchaseRequisitionRepository requisitions, ItemRepository items,
                               AuditLogService audit, CurrentUser currentUser, AppClock clock,
                               @Value("${eduasset.requesting-unit:WildCat Innovation Labs}")
                               String requestingUnit) {
        this.requisitions = requisitions;
        this.items = items;
        this.audit = audit;
        this.currentUser = currentUser;
        this.clock = clock;
        this.requestingUnit = requestingUnit;
    }

    // -------------------------------------------------------------------------
    // The trigger
    // -------------------------------------------------------------------------

    /**
     * Brings the item's open PR in line with its current forecast. Runs inside the recompute's
     * transaction, so a rolled-back recompute also rolls back the PR and its audit entry.
     *
     * <ul>
     *   <li>alerting, no open PR: draft one, audited {@code PR_DRAFTED}</li>
     *   <li>alerting, open PR exists: no change, no audit (recalculation must not duplicate)</li>
     *   <li>OK or NO_RECENT_USE, open PR exists: supersede it, audited {@code PR_SUPERSEDED}</li>
     *   <li>OK or NO_RECENT_USE, no open PR: nothing to do</li>
     * </ul>
     *
     * @return the open PR number after reconciling, or null when the item has none
     */
    @Transactional
    public String reconcile(PrSnapshot snapshot) {
        Optional<PurchaseRequisitionEntity> open = openFor(snapshot.itemId());

        if (!snapshot.isAlerting()) {
            open.ifPresent(pr -> {
                pr.supersede();
                requisitions.save(pr);
                audit.record(currentUser, "PR_SUPERSEDED", "PURCHASE_REQUISITION", pr.getPrNumber(),
                        "Item " + snapshot.itemId() + " returned to " + snapshot.status()
                                + "; requisition closed.");
            });
            return null;
        }

        if (open.isPresent()) {
            // Already drafted for this alert. Deliberately no write and no audit entry.
            return open.get().getPrNumber();
        }

        return draft(snapshot);
    }

    private String draft(PrSnapshot snapshot) {
        int quantity = requestedQuantity(snapshot);
        PurchaseRequisitionEntity pr = new PurchaseRequisitionEntity(
                nextPrNumber(), snapshot, requestingUnit, quantity, clock.now());
        try {
            requisitions.saveAndFlush(pr);
        } catch (DataIntegrityViolationException ex) {
            // Another transaction drafted this item's PR, or claimed this number, first. The unique
            // index did its job; fall back to whatever is now open rather than failing the recompute.
            return openFor(snapshot.itemId())
                    .map(PurchaseRequisitionEntity::getPrNumber)
                    .orElseThrow(() -> ex);
        }

        audit.record(currentUser, "PR_DRAFTED", "PURCHASE_REQUISITION", pr.getPrNumber(),
                "Drafted for " + snapshot.itemId() + ": stock " + snapshot.stock()
                        + ", BR " + snapshot.burnRate() + "/day (" + snapshot.basis().token()
                        + "), depletion in " + snapshot.daysToDepletion()
                        + " days against a " + snapshot.triggerDays() + "-day trigger; requesting "
                        + quantity + " " + snapshot.unit() + ".");
        return pr.getPrNumber();
    }

    /**
     * What to order: enough to cover one lead time plus safety buffer at the current burn rate,
     * less what is already on the shelf, and never less than one unit. This mirrors the prototype's
     * PR form (ReorderAlerts.tsx, {@code max(1, ceil(BR * trigger) - stock)}); the contract lists
     * {@code requestedQuantity} as a field without giving the formula.
     */
    private static int requestedQuantity(PrSnapshot snapshot) {
        return Math.max(1, snapshot.projectedDemand() - snapshot.stock());
    }

    /**
     * Allocates {@code PR-<year>-<4 digits>}, the prototype's {@code PR-2026-0412} format.
     *
     * <p>Numbered from the highest sequence already present for the year, superseded rows included,
     * so a number is never reused. There is no sequence object: this is a year-scoped, zero-padded
     * document number the Property Office files, and a Postgres sequence would neither reset per
     * year nor leave room for the renumbering the office may ask for. Concurrent drafts collide on
     * the primary key, which {@link #draft} handles.
     */
    private String nextPrNumber() {
        String prefix = "PR-" + clock.today().getYear() + "-";
        Integer highest = requisitions.highestSequence(prefix);
        return prefix + String.format("%04d", (highest == null ? 0 : highest) + 1);
    }

    // -------------------------------------------------------------------------
    // Reads
    // -------------------------------------------------------------------------

    /**
     * {@code GET /items/{itemId}/purchase-requisition}: a pure read of what the last recompute
     * drafted. It does not recompute, so an item whose stock has fallen below its trigger since the
     * last recalculation or nightly refresh reports 404 until one of those runs. Drafting belongs
     * to {@code POST /reorder-alerts/recalculate} and the nightly job alone, so that reading a form
     * can never create a procurement document as a side effect.
     *
     * @throws ApiException 404 when the item does not exist or has no open requisition
     */
    @Transactional(readOnly = true)
    public PurchaseRequisitionDto openRequisition(String itemId) {
        ItemEntity item = items.findById(itemId)
                .orElseThrow(() -> ApiException.notFound("Item", itemId));
        PurchaseRequisitionEntity pr = openFor(itemId)
                .orElseThrow(() -> ApiException.notFound("Purchase requisition for item", itemId));
        return toDto(pr, item);
    }

    /**
     * Every item's open requisition number, keyed by item, for the reorder-alerts and forecast rows.
     * One query for the whole catalogue rather than one per item.
     */
    @Transactional(readOnly = true)
    public Map<String, String> openPrNumbersByItem() {
        Map<String, String> out = new HashMap<>();
        for (PurchaseRequisitionEntity pr
                : requisitions.findByStatusNot(PurchaseRequisitionStatus.SUPERSEDED)) {
            out.put(pr.getItemId(), pr.getPrNumber());
        }
        return out;
    }

    private Optional<PurchaseRequisitionEntity> openFor(String itemId) {
        return requisitions.findByItemIdAndStatusNot(itemId, PurchaseRequisitionStatus.SUPERSEDED);
    }

    private static PurchaseRequisitionDto toDto(PurchaseRequisitionEntity pr, ItemEntity item) {
        return new PurchaseRequisitionDto(
                pr.getPrNumber(),
                pr.getItemId(),
                item.getName(),
                item.getUnit(),
                pr.getRequestingUnit(),
                pr.getCurrentStock(),
                pr.getBrWindow(),
                pr.getBrSeason(),
                pr.getBurnRate(),
                pr.getBasis(),
                pr.getDaysToDepletion(),
                pr.getTriggerDays(),
                pr.getProjectedDemand(),
                pr.getRequestedQuantity(),
                pr.getStatus(),
                pr.getCreatedAt());
    }

    /**
     * A requisition by its own number, for the PDF renderer. Read-only: rendering a form is not an
     * event, so it changes nothing and audits nothing.
     *
     * @throws ApiException 404 when no such requisition exists
     */
    @Transactional(readOnly = true)
    public PurchaseRequisitionDto requisition(String prNumber) {
        PurchaseRequisitionEntity pr = requisitions.findById(prNumber)
                .orElseThrow(() -> ApiException.notFound("Purchase requisition", prNumber));
        return toDto(pr, itemOf(pr));
    }

    /**
     * {@code POST /items/{itemId}/purchase-requisition/print}: records that the form left the
     * building and moves a {@code DRAFTED} requisition to {@code PRINTED}.
     *
     * <p>Idempotent in status terms — an already-{@code PRINTED} requisition stays as it is — but
     * every call is audited, because each one is a separate occasion on which someone took the form
     * away, and the Property Office's audit trail should show all of them.
     *
     * @throws ApiException 404 when the item does not exist or has no open requisition
     */
    @Transactional
    public PurchaseRequisitionDto markPrinted(String itemId) {
        if (!items.existsById(itemId)) {
            throw ApiException.notFound("Item", itemId);
        }
        PurchaseRequisitionEntity pr = openFor(itemId)
                .orElseThrow(() -> ApiException.notFound("Purchase requisition for item", itemId));

        boolean firstPrint = pr.getStatus() == PurchaseRequisitionStatus.DRAFTED;
        pr.markPrinted();
        requisitions.save(pr);
        audit.record(currentUser, "PR_PRINTED", "PURCHASE_REQUISITION", pr.getPrNumber(),
                (firstPrint ? "Form printed for item " : "Form reprinted for item ")
                        + pr.getItemId() + ".");

        return toDto(pr, itemOf(pr));
    }

    private ItemEntity itemOf(PurchaseRequisitionEntity pr) {
        return items.findById(pr.getItemId())
                .orElseThrow(() -> ApiException.notFound("Item", pr.getItemId()));
    }
}
