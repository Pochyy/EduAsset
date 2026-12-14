package edu.cit.eduasset.intake;

import java.util.List;

/**
 * The AI Gateway's view of the vision model (SDD class diagram A5): one photo in, a name and a
 * category out. Behind an interface so the provider can be changed, or replaced with a stub in
 * tests, without touching intake.
 */
public interface VisionAiClient {

    /** What the AI may return (FR-4.04): never a quantity, serial or "newness" (FR-4.10). */
    record AiSuggestion(String name, String category) {
    }

    /** The AI could not give a suggestion: timeout, provider error, rate limit, or not configured. */
    class AiUnavailableException extends RuntimeException {
        public AiUnavailableException(String reason) {
            super(reason);
        }
    }

    /**
     * Suggests the item's name and category.
     *
     * @param image      the photo bytes (JPEG or PNG); nothing else about the user is sent (NFR-C2)
     * @param mimeType   {@code image/jpeg} or {@code image/png}
     * @param categories the fixed category list the answer must come from
     * @return the suggestion; {@code category} is null when the model answered outside the list
     * @throws AiUnavailableException when no usable answer came back in time
     */
    AiSuggestion suggest(byte[] image, String mimeType, List<String> categories);
}
