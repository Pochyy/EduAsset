package edu.cit.eduasset.intake;

import edu.cit.eduasset.common.AuthenticatedUser;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * SDD Module 4: {@code POST /intake} saves a confirmed intake (FR-4.05 to FR-4.08). The AI
 * suggestion ({@code POST /intake/suggest}) is a separate step; manual registration (FR-4.09,
 * NFR-R1) uses this endpoint directly, so it works whether or not the AI is available.
 */
@RestController
@RequestMapping("/intake")
public class IntakeController {

    private final IntakeService intake;

    IntakeController(IntakeService intake) {
        this.intake = intake;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('CENTRAL_CUSTODIAN')")
    public IntakeResult save(@Valid @RequestBody IntakeRequest body,
                             @AuthenticationPrincipal AuthenticatedUser actor) {
        return intake.save(body, actor);
    }
}
