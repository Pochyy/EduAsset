package edu.cit.eduasset.common.pdf;

import edu.cit.eduasset.common.PdfService;
import edu.cit.eduasset.demand.requisition.PurchaseRequisitionPdfLayout;
import edu.cit.eduasset.demand.requisition.PurchaseRequisitionService;
import edu.cit.eduasset.maintenance.CondemnationPdfLayout;
import edu.cit.eduasset.units.QrLabelService;
import java.util.List;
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
    private final QrLabelService labels;
    private final CondemnationPdfLayout condemnationLayout;

    PdfServiceImpl(PurchaseRequisitionService requisitions,
                   PurchaseRequisitionPdfLayout purchaseRequisitionLayout,
                   QrLabelService labels,
                   CondemnationPdfLayout condemnationLayout) {
        this.requisitions = requisitions;
        this.purchaseRequisitionLayout = purchaseRequisitionLayout;
        this.labels = labels;
        this.condemnationLayout = condemnationLayout;
    }

    @Override
    public byte[] purchaseRequisition(String prNumber) {
        // Pure rendering: recording that the form was printed is the print endpoint's job.
        return purchaseRequisitionLayout.render(requisitions.requisition(prNumber));
    }

    @Override
    public byte[] condemnationForm(String condemnationId) {
        return condemnationLayout.render(condemnationId);
    }

    @Override
    public byte[] labelSheet(List<String> assetIds) {
        return labels.sheet(assetIds);
    }
}
