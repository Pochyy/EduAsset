package edu.cit.eduasset.common;

/**
 * OpenPDF helper shared across modules. Dev A provides the base implementation.
 * Dev B uses it for the condemnation form ({@code GET /condemnations/{id}/pdf}) and label sheets
 * ({@code GET /intake/{id}/labels}).
 */
public interface PdfService {

    /**
     * Renders the Purchase Requisition PDF for a given PR number.
     *
     * @param prNumber the requisition ID
     * @return raw PDF bytes ready to stream as {@code application/pdf}
     */
    byte[] purchaseRequisition(String prNumber);

    /**
     * Renders the CIT Property Office condemnation/disposal form.
     *
     * @param condemnationId the condemnation record ID
     * @return raw PDF bytes
     */
    byte[] condemnationForm(String condemnationId);

    /**
     * Renders a 24-per-A4-page QR label sheet for the given units, in that order (FR-3.04,
     * SDD {@code POST /qr-sheets}). A lot intake has no per-unit QR codes and never calls this.
     *
     * @param assetIds the units to label
     * @return raw PDF bytes
     */
    byte[] labelSheet(java.util.List<String> assetIds);
}
