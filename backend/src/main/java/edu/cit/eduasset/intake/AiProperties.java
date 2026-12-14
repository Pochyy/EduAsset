package edu.cit.eduasset.intake;

import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code eduasset.ai.*}: the vision AI behind the AI Gateway (SDD; FR-4.03, NFR-P3, NFR-S4). The key
 * comes from the {@code VISION_AI_API_KEY} environment variable and never leaves the server.
 *
 * @param apiKey           the provider key; blank means the AI is not configured (manual intake only)
 * @param model            the model ID, e.g. {@code gemini-3.5-flash-lite}
 * @param baseUrl          the provider's REST base URL
 * @param timeoutSeconds   the whole-call budget (NFR-P3: 10 seconds, then manual entry)
 * @param costPerRequestPhp estimated cost of one suggestion, counted against the monthly cap
 */
@ConfigurationProperties(prefix = "eduasset.ai")
public record AiProperties(
        String apiKey,
        String model,
        String baseUrl,
        int timeoutSeconds,
        BigDecimal costPerRequestPhp) {

    public boolean configured() {
        return apiKey != null && !apiKey.isBlank();
    }

    /** Never print the key. */
    @Override
    public String toString() {
        return "AiProperties[model=" + model + ", baseUrl=" + baseUrl + ", timeoutSeconds="
                + timeoutSeconds + ", costPerRequestPhp=" + costPerRequestPhp + ", apiKey=***]";
    }
}
