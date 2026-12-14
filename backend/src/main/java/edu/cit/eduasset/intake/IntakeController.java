package edu.cit.eduasset.intake;

import edu.cit.eduasset.common.AuthenticatedUser;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * SDD Module 4: {@code POST /intake} saves a confirmed intake (FR-4.05 to FR-4.08). The AI
 * suggestion ({@code POST /intake/suggest}) is a separate step; manual registration (FR-4.09,
 * NFR-R1) uses this endpoint directly, so it works whether or not the AI is available.
 */
@RestController
@RequestMapping("/intake")
public class IntakeController {

    private final IntakeService intake;
    private final AiSuggestionService ai;

    IntakeController(IntakeService intake, AiSuggestionService ai) {
        this.intake = intake;
        this.ai = ai;
    }

    /**
     * SDD {@code POST /intake/suggest}: one photo of one item type in, a suggested name and
     * category out. 503 {@code AI_UNAVAILABLE} or {@code AI_CAP_REACHED} sends the user to manual
     * registration (FR-4.09).
     */
    @PostMapping(value = "/suggest", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('CENTRAL_CUSTODIAN')")
    public AiSuggestionService.Suggestion suggest(@RequestPart(name = "photo", required = false) MultipartFile photo,
                                                  @AuthenticationPrincipal AuthenticatedUser actor) {
        return ai.suggest(photo, actor);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('CENTRAL_CUSTODIAN')")
    public IntakeResult save(@Valid @RequestBody IntakeRequest body,
                             @AuthenticationPrincipal AuthenticatedUser actor) {
        return intake.save(body, actor);
    }
}
