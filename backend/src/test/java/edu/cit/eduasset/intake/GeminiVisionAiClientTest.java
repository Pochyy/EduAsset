package edu.cit.eduasset.intake;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.net.SocketTimeoutException;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * The Gemini client against a mocked Gemini API (no network): request shape, parsing, and the
 * failures that send intake to manual registration (FR-4.03, FR-4.04, FR-4.09, FR-4.10, NFR-P3).
 */
class GeminiVisionAiClientTest {

    private static final String URL = "http://ai.test/v1beta/models/gemini-test:generateContent";
    private static final List<String> CATEGORIES = List.of("DURABLE", "DURABLE_PERIPHERAL", "CONSUMABLE");
    private static final byte[] PHOTO = {(byte) 0xff, (byte) 0xd8, (byte) 0xff};

    private MockRestServiceServer server;
    private GeminiVisionAiClient client;

    private static AiProperties properties(String key) {
        return new AiProperties(key, "gemini-test", "http://ai.test/v1beta", 10, new BigDecimal("0.10"));
    }

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new GeminiVisionAiClient(properties("test-key"), builder.build(), new ObjectMapper());
    }

    /** A Gemini generateContent reply whose text part is {@code answerJson}. */
    private static String reply(String answerJson) {
        String escaped = answerJson.replace("\\", "\\\\").replace("\"", "\\\"");
        return "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"" + escaped + "\"}]}}]}";
    }

    @Test
    @DisplayName("sends the photo and the category list with the key in the header, and reads {name, category}")
    void success() {
        server.expect(requestTo(URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("x-goog-api-key", "test-key"))
                .andExpect(jsonPath("$.contents[0].parts[0].inline_data.mime_type").value("image/jpeg"))
                .andExpect(jsonPath("$.contents[0].parts[0].inline_data.data").value("/9j/"))
                .andExpect(jsonPath("$.generationConfig.responseMimeType").value("application/json"))
                .andExpect(jsonPath("$.generationConfig.responseSchema.properties.category.enum.length()").value(3))
                .andRespond(withSuccess(reply("{\"name\": \"Keyboard\", \"category\": \"DURABLE_PERIPHERAL\"}"),
                        MediaType.APPLICATION_JSON));

        VisionAiClient.AiSuggestion suggestion = client.suggest(PHOTO, "image/jpeg", CATEGORIES);

        assertThat(suggestion.name()).isEqualTo("Keyboard");
        assertThat(suggestion.category()).isEqualTo("DURABLE_PERIPHERAL");
        server.verify();
    }

    @Test
    @DisplayName("a category outside the fixed list comes back as null; extra fields such as a count are ignored")
    void categoryOutsideListIsNull() {
        server.expect(requestTo(URL)).andRespond(withSuccess(
                reply("{\"name\": \"Keyboard\", \"category\": \"ELECTRONICS\", \"quantity\": 12}"),
                MediaType.APPLICATION_JSON));

        VisionAiClient.AiSuggestion suggestion = client.suggest(PHOTO, "image/jpeg", CATEGORIES);

        assertThat(suggestion.name()).isEqualTo("Keyboard");
        assertThat(suggestion.category()).isNull();
    }

    @Test
    @DisplayName("429 RESOURCE_EXHAUSTED (free-tier limit) means AI unavailable")
    void rateLimited() {
        server.expect(requestTo(URL)).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS)
                .body("{\"error\":{\"status\":\"RESOURCE_EXHAUSTED\"}}").contentType(MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.suggest(PHOTO, "image/jpeg", CATEGORIES))
                .isInstanceOf(VisionAiClient.AiUnavailableException.class)
                .hasMessageContaining("429");
    }

    @Test
    @DisplayName("a timeout means AI unavailable (NFR-P3: then manual entry)")
    void timeout() {
        server.expect(requestTo(URL)).andRespond(withException(new SocketTimeoutException("Read timed out")));

        assertThatThrownBy(() -> client.suggest(PHOTO, "image/jpeg", CATEGORIES))
                .isInstanceOf(VisionAiClient.AiUnavailableException.class)
                .hasMessageContaining("did not answer within 10 seconds");
    }

    @Test
    @DisplayName("an answer that cannot name the item means AI unavailable")
    void noName() {
        server.expect(requestTo(URL)).andRespond(withSuccess(
                reply("{\"name\": \"null\", \"category\": \"CONSUMABLE\"}"), MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.suggest(PHOTO, "image/jpeg", CATEGORIES))
                .isInstanceOf(VisionAiClient.AiUnavailableException.class);
    }

    @Test
    @DisplayName("no key configured: no request is made, and the key never appears in a message")
    void notConfigured() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer idle = MockRestServiceServer.bindTo(builder).build();
        GeminiVisionAiClient unconfigured =
                new GeminiVisionAiClient(properties(""), builder.build(), new ObjectMapper());

        assertThatThrownBy(() -> unconfigured.suggest(PHOTO, "image/jpeg", CATEGORIES))
                .isInstanceOf(VisionAiClient.AiUnavailableException.class)
                .hasMessageContaining("not configured");
        idle.verify();
        assertThat(properties("secret-value").toString()).doesNotContain("secret-value");
    }
}
