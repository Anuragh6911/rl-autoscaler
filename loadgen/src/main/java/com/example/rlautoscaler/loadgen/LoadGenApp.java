package com.example.rlautoscaler.loadgen;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Load generator that hammers the work service with a 4-phase bursty pattern.
 * Phases: (5 RPS, n=1000) -> (40 RPS, n=2000) -> (5 RPS, n=800) -> (60 RPS, n=2500)
 * Each phase lasts 60 seconds, then repeats.
 */
public class LoadGenApp {
    
    private static final Logger logger = LoggerFactory.getLogger(LoadGenApp.class);
    
    // Default configuration
    private static final String DEFAULT_TARGET_URL = "http://work-svc.rl-auto.svc.cluster.local/work";
    private static final int PHASE_DURATION_SECONDS = 60;
    
    // Load phases: [RPS, N_VALUE]
    private static final int[][] LOAD_PHASES = {
        {5, 1000},   // Phase 1: Low load, medium work
        {40, 2000},  // Phase 2: High load, high work
        {5, 800},    // Phase 3: Low load, low work
        {60, 2500}   // Phase 4: Very high load, very high work
    };
    
    private final HttpClient httpClient;
    private final String targetUrl;
    private final ScheduledExecutorService scheduler;
    private final AtomicLong requestCount = new AtomicLong(0);
    private final AtomicLong successCount = new AtomicLong(0);
    private final AtomicLong errorCount = new AtomicLong(0);
    
    private volatile int currentPhase = 0;
    private volatile boolean running = true;
    
    public LoadGenApp(String targetUrl) {
        this.targetUrl = targetUrl;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(2))
                .build();
        this.scheduler = Executors.newScheduledThreadPool(4);
    }
    
    public void start() {
        logger.info("Starting load generator targeting: {}", targetUrl);
        logger.info("Load phases: {} seconds each", PHASE_DURATION_SECONDS);
        for (int i = 0; i < LOAD_PHASES.length; i++) {
            logger.info("  Phase {}: {} RPS, n={}", i + 1, LOAD_PHASES[i][0], LOAD_PHASES[i][1]);
        }
        
        // Schedule phase transitions
        scheduler.scheduleAtFixedRate(this::nextPhase, PHASE_DURATION_SECONDS, PHASE_DURATION_SECONDS, TimeUnit.SECONDS);
        
        // Schedule statistics logging
        scheduler.scheduleAtFixedRate(this::logStats, 10, 10, TimeUnit.SECONDS);
        
        // Start initial phase
        startCurrentPhase();
        
        // Add shutdown hook
        Runtime.getRuntime().addShutdownHook(new Thread(this::shutdown));
    }
    
    private void nextPhase() {
        currentPhase = (currentPhase + 1) % LOAD_PHASES.length;
        logger.info("Switching to phase {}: {} RPS, n={}", 
                currentPhase + 1, LOAD_PHASES[currentPhase][0], LOAD_PHASES[currentPhase][1]);
        startCurrentPhase();
    }
    
    private void startCurrentPhase() {
        int rps = LOAD_PHASES[currentPhase][0];
        int nValue = LOAD_PHASES[currentPhase][1];
        
        // Calculate interval between requests in milliseconds
        long intervalMs = 1000L / rps;
        
        // Schedule requests at the target RPS
        scheduler.scheduleAtFixedRate(() -> sendRequest(nValue), 0, intervalMs, TimeUnit.MILLISECONDS);
    }
    
    private void sendRequest(int nValue) {
        if (!running) return;
        
        try {
            String url = targetUrl + "?n=" + nValue;
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofSeconds(2))
                    .GET()
                    .build();
            
            requestCount.incrementAndGet();
            
            // Fire and forget with sendAsync
            CompletableFuture<HttpResponse<String>> future = httpClient.sendAsync(
                    request, HttpResponse.BodyHandlers.ofString());
            
            future.whenComplete((response, throwable) -> {
                if (throwable != null) {
                    errorCount.incrementAndGet();
                    logger.debug("Request failed: {}", throwable.getMessage());
                } else if (response.statusCode() >= 200 && response.statusCode() < 300) {
                    successCount.incrementAndGet();
                    logger.debug("Request succeeded: {} - {}", response.statusCode(), response.body());
                } else {
                    errorCount.incrementAndGet();
                    logger.debug("Request failed with status: {}", response.statusCode());
                }
            });
            
        } catch (Exception e) {
            errorCount.incrementAndGet();
            logger.debug("Request creation failed: {}", e.getMessage());
        }
    }
    
    private void logStats() {
        long total = requestCount.get();
        long success = successCount.get();
        long errors = errorCount.get();
        double successRate = total > 0 ? (double) success / total * 100 : 0;
        
        logger.info("Phase {}: Requests={}, Success={}, Errors={}, Success Rate={:.1f}%", 
                currentPhase + 1, total, success, errors, successRate);
    }
    
    private void shutdown() {
        logger.info("Shutting down load generator...");
        running = false;
        scheduler.shutdown();
        try {
            if (!scheduler.awaitTermination(5, TimeUnit.SECONDS)) {
                scheduler.shutdownNow();
            }
        } catch (InterruptedException e) {
            scheduler.shutdownNow();
            Thread.currentThread().interrupt();
        }
        
        // Final stats
        logStats();
        logger.info("Load generator stopped");
    }
    
    public static void main(String[] args) {
        // Allow target URL override via environment variable or system property
        String targetUrl = System.getenv("TARGET_URL");
        if (targetUrl == null) {
            targetUrl = System.getProperty("target.url", DEFAULT_TARGET_URL); //get the url from the env.
        }
        
        logger.info("Load Generator starting...");
        LoadGenApp loadGen = new LoadGenApp(targetUrl);
        loadGen.start();
        
        // Keep main thread alive
        try {
            Thread.currentThread().join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            logger.info("Main thread interrupted, shutting down...");
        }
    }
}
