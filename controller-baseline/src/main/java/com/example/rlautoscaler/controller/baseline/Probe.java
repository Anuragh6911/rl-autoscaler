package com.example.rlautoscaler.controller.baseline;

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
 * Probes the target service to measure P95 latency for baseline controller.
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
        this.executor = Executors.newFixedThreadPool(20);
        this.metrics = new Metrics(1000);
        
        logger.info("Baseline Probe initialized for URL: {}", probeUrl);
    }
    
    /**
     * Sample P95 latency by firing concurrent GET requests.
     */
    public double sampleP95(int samples, int timeoutMs) {
        logger.debug("Sampling P95 with {} requests, {}ms timeout", samples, timeoutMs);
        
        metrics.clear();
        AtomicInteger completedRequests = new AtomicInteger(0);
        
        CompletableFuture<Void>[] futures = new CompletableFuture[samples];
        
        for (int i = 0; i < samples; i++) {
            futures[i] = CompletableFuture.runAsync(() -> {
                sendSingleRequest(timeoutMs, completedRequests);
            }, executor);
        }
        
        try {
            CompletableFuture.allOf(futures).get(timeoutMs + 1000, TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            logger.debug("Some requests timed out or failed: {}", e.getMessage());
        }
        
        int count = metrics.count();
        
        if (count == 0) {
            logger.warn("No successful samples from {} requests", completedRequests.get());
            return -1.0;
        }
        
        double p95 = metrics.p95();
        logger.debug("Probe completed: {} samples, P95={:.1f}ms", count, p95);
        
        return p95;
    }
    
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
            metrics.record(latencyMs, success);
            
        } catch (Exception e) {
            long endTime = System.nanoTime();
            double latencyMs = (endTime - startTime) / 1_000_000.0;
            metrics.record(latencyMs, false);
        } finally {
            completedRequests.incrementAndGet();
        }
    }
    
    public void shutdown() {
        logger.info("Shutting down baseline probe executor...");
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
