package edu.cit.eduasset.common.enums;

/**
 * Lifecycle of a drafted Purchase Requisition (API-CONTRACT §5, {@code purchase_requisitions.status}).
 *
 * <p>{@code DRAFTED} and {@code PRINTED} are both <em>open</em>: the partial unique index
 * {@code ux_pr_open_item} allows only one of them per item, which is what makes a recalculation
 * unable to draft a duplicate. {@code SUPERSEDED} is the closed, terminal state written when the
 * item stops alerting.
 */
public enum PurchaseRequisitionStatus {
    DRAFTED,
    PRINTED,
    SUPERSEDED;

    /** True while this PR still occupies the one-open-PR-per-item slot. */
    public boolean isOpen() {
        return this != SUPERSEDED;
    }
}
