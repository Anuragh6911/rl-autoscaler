package com.example.rlautoscaler.controller.rl;

import com.example.rlautoscaler.common.Metrics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Probes the target service to measure P95 latency.
 */
public class Probe {
    
    private static final Logger logger = LoggerFactory.getLogger(Probe.class);
    
    private final String probeUrl;
    private final HttpClient httpClient;
    private final ExecutorService executor;
    private final Metrics metrics;
    
    public Probe(String probeUrl) {
        this.probeUrl = probeUrl;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(2))
                .build();
        this.executor = Executors.newFixedThreadPool(20); // Pool for concurrent requests
        this.metrics = new Metrics(1000); // Buffer for measurements
        
        logger.info("Probe initialized for URL: {}", probeUrl);
    }
    
    /**
     * Sample P95 latency by firing concurrent GET requests.
     * 
     * @param samples number of concurrent requests to send
     * @param timeoutMs timeout for each request in milliseconds
     * @return P95 latency in milliseconds, or -1 if no successful samples
     */
    public double sampleP95(int samples, int timeoutMs) {
        logger.debug("Sampling P95 with {} requests, {}ms timeout", samples, timeoutMs);
        
        // Clear previous measurements
        metrics.clear();
        
        AtomicInteger completedRequests = new AtomicInteger(0);
        
        // Create and submit all requests
        CompletableFuture<Void>[] futures = new CompletableFuture[samples];
        
        for (int i = 0; i < samples; i++) {
            futures[i] = CompletableFuture.runAsync(() -> {
                sendSingleRequest(timeoutMs, completedRequests);
            }, executor);
        }
        
        // Wait for all requests to complete or timeout
        try {
            CompletableFuture.allOf(futures).get(timeoutMs + 1000, TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            logger.debug("Some requests timed out or failed: {}", e.getMessage());
        }
        
        int completed = completedRequests.get();
        int count = metrics.count();
        
        if (count == 0) {
            logger.warn("No successful samples from {} requests", completed);
            return -1.0; // Indicate failure
        }
        
        double p95 = metrics.p95();
        double avg = metrics.avg();
        double errorRate = metrics.errorRate();
        
        logger.debug("Probe completed: {}/{} requests, {} samples, P95={:.1f}ms, avg={:.1f}ms, errorRate={:.3f}", 
                completed, samples, count, p95, avg, errorRate);
        
        return p95;
    }
    
    /**
     * Send a single HTTP request and record the result.
     */
    private void sendSingleRequest(int timeoutMs, AtomicInteger completedRequests) {
        long startTime = System.nanoTime();
        
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(probeUrl))
                    .timeout(Duration.ofMillis(timeoutMs))
                    .GET()
                    .build();
            
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            
            long endTime = System.nanoTime();
            double latencyMs = (endTime - startTime) / 1_000_000.0;
            
            boolean success = response.statusCode() >= 200 && response.statusCode() < 300;
            
            // Record the measurement (latency and success/error flag)
            metrics.record(latencyMs, success);
            
            if (success) {
                logger.trace("Request succeeded: {:.1f}ms", latencyMs);
            } else {
                logger.trace("Request failed with status: {}", response.statusCode());
            }
            
        } catch (Exception e) {
            // For timeouts/errors, record as error but don't inject huge latency
            // Just mark the error rate for potential later use
            long endTime = System.nanoTime();
            double latencyMs = (endTime - startTime) / 1_000_000.0;
            
            // Record failed request with actual elapsed time (not artificial high latency)
            metrics.record(latencyMs, false);
            
            logger.trace("Request failed: {}", e.getMessage());
        } finally {
            completedRequests.incrementAndGet();
        }
    }
    
    /**
     * Get current metrics snapshot for debugging.
     */
    public String getMetricsSnapshot() {
        return metrics.snapshot();
    }
    
    /**
     * Shutdown the probe executor.
     */
    public void shutdown() {
        logger.info("Shutting down probe executor...");
        executor.shutdown();
        try {
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
