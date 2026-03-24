package com.finops.worker.testutil;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * JUnit 5 condition utility for checking Ollama availability.
 *
 * <p><strong>v2 Refinements (Research Reports 1-3):</strong>
 * <ul>
 *   <li>Dynamic URL resolution via {@code OLLAMA_BASE_URL} env var — fixes
 *       Docker-in-Docker CI/CD failures where {@code localhost} resolves to
 *       the test container, not the Ollama host container.</li>
 *   <li>Model presence check — verifies {@code qwen3:4b} is in the
 *       {@code /api/tags} response, not just that the daemon is running.
 *       Without this, Spring AI context fails when weights haven't been
 *       pulled yet.</li>
 * </ul>
 *
 * <p>Usage in test classes:
 * <pre>{@code
 * @DisabledIf("com.finops.worker.testutil.OllamaCondition#isOllamaUnavailable")
 * class LiveAIInferenceE2ETest { ... }
 * }</pre>
 */
public final class OllamaCondition {

    /** Default Ollama endpoint — overridable via OLLAMA_BASE_URL env var. */
    private static final String DEFAULT_BASE_URL = "http://localhost:11434";

    /** Required model for financial reconciliation AI. */
    private static final String REQUIRED_MODEL = "qwen3";

    private OllamaCondition() {} // utility class

    /**
     * Resolves the Ollama base URL from the environment or defaults to localhost.
     * Matches the application.yml pattern: {@code ${OLLAMA_BASE_URL:http://127.0.0.1:11434}}
     */
    public static String resolveBaseUrl() {
        return System.getenv().getOrDefault("OLLAMA_BASE_URL", DEFAULT_BASE_URL);
    }

    /**
     * Returns {@code true} if Ollama is unavailable or the required model is not loaded.
     *
     * <p>Checks performed:
     * <ol>
     *   <li>HTTP GET to {@code /api/tags} — proves daemon is running</li>
     *   <li>Response body contains {@code "qwen3"} — proves model weights are pulled</li>
     * </ol>
     *
     * <p>Timeouts are set to 3 seconds to avoid blocking CI pipelines on
     * unreachable hosts.
     *
     * @return {@code true} if Ollama is unavailable (tests should be skipped)
     */
    public static boolean isOllamaUnavailable() {
        try {
            String baseUrl = resolveBaseUrl();
            HttpURLConnection conn = (HttpURLConnection)
                    URI.create(baseUrl + "/api/tags").toURL().openConnection();
            conn.setConnectTimeout(3000);
            conn.setReadTimeout(3000);
            conn.setRequestMethod("GET");

            if (conn.getResponseCode() != 200) {
                return true; // Daemon not responding correctly
            }

            // Parse response to verify model presence
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                StringBuilder body = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) {
                    body.append(line);
                }
                // Verify the required model is actually available
                return !body.toString().contains(REQUIRED_MODEL);
            }
        } catch (Exception e) {
            return true; // Ollama not running — skip tests gracefully
        }
    }
}
