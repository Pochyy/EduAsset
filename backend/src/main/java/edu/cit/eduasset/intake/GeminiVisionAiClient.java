package edu.cit.eduasset.intake;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * Google Gemini as the vision AI (SDD {@code HttpVisionAiClient}; FR-4.03, FR-4.04, FR-4.10,
 * NFR-P3, NFR-S4, NFR-C2).
 *
 * <ul>
 *   <li>The key is sent in the {@code x-goog-api-key} header from the server only, and never
 *       appears in a log line, exception message or response.</li>
 *   <li>Only the photo and the fixed category list are sent; nothing about the user.</li>
 *   <li>The answer is constrained to JSON {@code {name, category}} with {@code category} limited to
 *       the list. Anything else in the answer is ignored, so the AI can never set a quantity,
 *       serial number or newness.</li>
 *   <li>10-second budget (connect and read), then {@link AiUnavailableException}, as for a 429 or
 *       any other provider error; intake then falls back to manual entry (FR-4.09).</li>
 * </ul>
 */
@Component
public class GeminiVisionAiClient implements VisionAiClient {

    static final String PROMPT = """
            You help a school property office register items it has received.
            Look at the photo and identify the single type of item shown.
            Answer only with JSON: {"name": "<short generic item name, e.g. Keyboard>", "category": "<one of the allowed categories>"}.
            Allowed categories: %s.
            DURABLE is equipment kept for years; DURABLE_PERIPHERAL is a computer peripheral such as a keyboard, mouse or webcam; CONSUMABLE is used up (toner, paper, filament).
            Do not count the items, do not read serial numbers, and do not judge whether the item is new.
            """;

    private final AiProperties properties;
    private final RestClient http;
    private final ObjectMapper json;

    @Autowired
    GeminiVisionAiClient(AiProperties properties, RestClient.Builder builder, ObjectMapper json) {
        this(properties, builder.requestFactory(timeouts(properties)).build(), json);
    }

    /** For tests: a client already bound to a mock server. */
    GeminiVisionAiClient(AiProperties properties, RestClient http, ObjectMapper json) {
        this.properties = properties;
        this.http = http;
        this.json = json;
    }

    /** The NFR-P3 budget: connect within 5 s, whole answer within the timeout (10 s). */
    private static SimpleClientHttpRequestFactory timeouts(AiProperties properties) {
        int seconds = properties.timeoutSeconds() > 0 ? properties.timeoutSeconds() : 10;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(Math.min(5, seconds)));
        factory.setReadTimeout(Duration.ofSeconds(seconds));
        return factory;
    }

    @Override
    public AiSuggestion suggest(byte[] image, String mimeType, List<String> categories) {
        if (!properties.configured()) {
            throw new AiUnavailableException("The AI service is not configured on the server.");
        }
        String url = stripTrailingSlash(properties.baseUrl()) + "/models/" + properties.model() + ":generateContent";

        JsonNode response;
        try {
            response = http.post()
                    .uri(url)
                    .header("x-goog-api-key", properties.apiKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(requestBody(image, mimeType, categories))
                    .retrieve()
                    .body(JsonNode.class);
        } catch (RestClientResponseException ex) {
            int status = ex.getStatusCode().value();
            throw new AiUnavailableException(status == 429
                    ? "The AI service's usage limit was reached (HTTP 429)."
                    : "The AI service returned HTTP " + status + ".");
        } catch (ResourceAccessException ex) {
            throw new AiUnavailableException("The AI service did not answer within "
                    + properties.timeoutSeconds() + " seconds.");
        } catch (RestClientException ex) {
            throw new AiUnavailableException("The AI service could not be reached.");
        }
        return parse(response, categories);
    }

    Map<String, Object> requestBody(byte[] image, String mimeType, List<String> categories) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "OBJECT");
        schema.put("properties", Map.of(
                "name", Map.of("type", "STRING"),
                "category", Map.of("type", "STRING", "enum", categories)));
        schema.put("required", List.of("name", "category"));

        return Map.of(
                "contents", List.of(Map.of("parts", List.of(
                        Map.of("inline_data", Map.of(
                                "mime_type", mimeType,
                                "data", Base64.getEncoder().encodeToString(image))),
                        Map.of("text", PROMPT.formatted(String.join(", ", categories)))))),
                "generationConfig", Map.of(
                        "temperature", 0,
                        "maxOutputTokens", 200,
                        "responseMimeType", "application/json",
                        "responseSchema", schema));
    }

    /** {@code candidates[0].content.parts[0].text} holds the JSON answer. */
    AiSuggestion parse(JsonNode response, List<String> categories) {
        JsonNode text = response == null ? null
                : response.path("candidates").path(0).path("content").path("parts").path(0).path("text");
        if (text == null || !text.isTextual()) {
            throw new AiUnavailableException("The AI service gave no answer.");
        }
        JsonNode answer;
        try {
            answer = json.readTree(text.asText());
        } catch (Exception ex) {
            throw new AiUnavailableException("The AI service's answer was not valid JSON.");
        }
        String name = answer.path("name").asText("").trim();
        if (name.isEmpty() || name.equalsIgnoreCase("null")) {
            throw new AiUnavailableException("The AI service could not name the item.");
        }
        if (name.length() > 160) {
            name = name.substring(0, 160);
        }
        String category = answer.path("category").asText("").trim().toUpperCase(java.util.Locale.ROOT);
        return new AiSuggestion(name, categories.contains(category) ? category : null);
    }

    private static String stripTrailingSlash(String url) {
        return url != null && url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
