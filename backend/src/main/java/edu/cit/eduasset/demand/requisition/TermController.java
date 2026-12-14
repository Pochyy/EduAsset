package edu.cit.eduasset.demand.requisition;

import java.time.LocalDate;
import java.util.List;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /terms}: the academic terms, newest first, so the Custodian can pick the term for the
 * FR-1.16 variance report ({@code GET /requisitions/term-report?term=}). Read-only.
 */
@RestController
@PreAuthorize("hasRole('CENTRAL_CUSTODIAN')")
public class TermController {

    /** One term; {@code current} marks the term new requisitions are measured in. */
    public record TermDto(String termId, String label, LocalDate startsOn, int weeksInTerm, boolean current) {
    }

    private final TermRepository terms;

    TermController(TermRepository terms) {
        this.terms = terms;
    }

    @GetMapping("/terms")
    @Transactional(readOnly = true)
    public List<TermDto> list() {
        return terms.findAll(Sort.by(Sort.Direction.DESC, "startsOn")).stream()
                .map(t -> new TermDto(t.getTermId(), t.getLabel(), t.getStartsOn(), t.getWeeksInTerm(), t.isCurrent()))
                .toList();
    }
}
