package edu.cit.eduasset.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Typed view of the {@code eduasset.*} settings in application.yml. Values come from environment
 * variables only; see .env.example for the names.
 */
@ConfigurationProperties(prefix = "eduasset")
public record EduAssetProperties(
        String zone,
        Jwt jwt,
        Supabase supabase,
        Cors cors,
        Seed seed) {

    public record Jwt(String secret, int ttlHours) {
    }

    public record Supabase(String url, String secretKey, String bucket, int signedUrlTtlSeconds) {

        /** Never print the key. */
        @Override
        public String toString() {
            return "Supabase[url=" + url + ", bucket=" + bucket + ", secretKey=***]";
        }
    }

    public record Cors(List<String> allowedOrigins) {
    }

    public record Seed(String path, String userPassword) {

        @Override
        public String toString() {
            return "Seed[path=" + path + ", userPassword=***]";
        }
    }

    @Override
    public String toString() {
        return "EduAssetProperties[zone=" + zone + ", supabase=" + supabase + ", seed=" + seed + ", jwt=***]";
    }
}
