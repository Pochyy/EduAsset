package edu.cit.eduasset.common.pdf;

import edu.cit.eduasset.common.PdfService;
import edu.cit.eduasset.demand.requisition.PurchaseRequisitionPdfLayout;
import edu.cit.eduasset.demand.requisition.PurchaseRequisitionService;
import org.springframework.stereotype.Service;

/**
 * Wires each form's layout class to the shared {@link PdfDoc} helpers.
 *
 * <p>This class is only a switchboard on purpose: the PDF mechanics live in {@link PdfDoc} and each
 * form's wording and field order live in its own module's layout class. Dev B adds the
 * condemnation form and label sheet by writing a layout beside the units and intake modules and
 * replacing the two stubs below; nothing in {@link PdfDoc} needs to change for either.
 */
@Service
class PdfServiceImpl implements PdfService {

    private final PurchaseRequisitionService requisitions;
    private final PurchaseRequisitionPdfLayout purchaseRequisitionLayout;

    PdfServiceImpl(PurchaseRequisitionService requisitions,
                   PurchaseRequisitionPdfLayout purchaseRequisitionLayout) {
        this.requisitions = requisitions;
        this.purchaseRequisitionLayout = purchaseRequisitionLayout;
    }

    @Override
    public byte[] purchaseRequisition(String prNumber) {
        // Pure rendering: recording that the form was printed is the print endpoint's job.
        return purchaseRequisitionLayout.render(requisitions.requisition(prNumber));
    }

    @Override
    public byte[] condemnationForm(String condemnationId) {
        throw new UnsupportedOperationException(
                "Condemnation form layout is Dev B's (GET /condemnations/{id}/pdf). "
                        + "Add a CondemnationPdfLayout in the units module and call it from here; "
                        + "PdfDoc already provides the header band, key/value table and signature strip.");
    }

    @Override
    public byte[] labelSheet(String intakeId) {
        throw new UnsupportedOperationException(
                "Label sheet layout is Dev B's (GET /intake/{id}/labels). "
                        + "Add an IntakeLabelPdfLayout in the intake module and call it from here; "
                        + "PdfDoc.grid(columns, cellHeightPt, cells) lays out the 24-per-A4 sheet.");
    }
}
