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
     * Renders a 24-per-A4-page QR label sheet for the given intake session.
     *
     * @param intakeId the intake session ID
     * @return raw PDF bytes, or empty array for a lot intake (no per-unit QR codes)
     */
    byte[] labelSheet(String intakeId);
}
