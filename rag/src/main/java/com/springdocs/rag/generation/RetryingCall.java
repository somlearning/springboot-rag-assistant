package com.springdocs.rag.generation;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;

import java.util.function.Supplier;

/**
 * Shared retry policy for all LLM providers:
 *  - 429 (rate limited) and 5xx (server errors, incl. Anthropic's 529 "overloaded") are retried with backoff
 *  - other 4xx (bad request, bad key...) fail immediately with the provider's own error message
 *  - connection failures (e.g. Ollama not running) fail immediately with a clear hint
 */
final class RetryingCall {

    private static final Logger log = LoggerFactory.getLogger(RetryingCall.class);

    private RetryingCall() {
    }

    static <T> T execute(String provider, int maxAttempts, long initialWaitMillis, Supplier<T> call) {
        long waitMillis = initialWaitMillis;
        for (int attempt = 1; ; attempt++) {
            try {
                return call.get();
            } catch (HttpClientErrorException.TooManyRequests | HttpServerErrorException e) {
                if (attempt == maxAttempts) {
                    throw new IllegalStateException(provider + " still failing after " + maxAttempts + " attempts ("
                            + e.getStatusCode() + "): " + e.getResponseBodyAsString(), e);
                }
                log.warn("{} returned {} (attempt {}/{}), retrying in {} s. Message: {}",
                        provider, e.getStatusCode(), attempt, maxAttempts, waitMillis / 1000, e.getResponseBodyAsString());
                sleep(waitMillis);
                waitMillis = Math.min(waitMillis * 2, 60_000);
            } catch (HttpClientErrorException e) {
                throw new IllegalStateException(provider + " rejected the request (" + e.getStatusCode() + "): "
                        + e.getResponseBodyAsString(), e);
            } catch (ResourceAccessException e) {
                throw new IllegalStateException("Could not reach " + provider + ": " + e.getMessage()
                        + (provider.equals("ollama") ? " (is Ollama running? start it with: ollama serve)" : ""), e);
            }
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting to retry", e);
        }
    }
}
