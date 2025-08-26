package com.example.rlautoscaler.controller.baseline;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * Baseline threshold-based autoscaler controller.
 * Simple rules: scale up if P95 > 250ms, scale down if P95 < 120ms.
 */
public class BaselineMain {
    
    private static final Logger logger = LoggerFactory.getLogger(BaselineMain.class);
    private static final DateTimeFormatter TIMESTAMP_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    
    private final Config config;
    private final Probe probe;
    private final K8sClient k8sClient;
    
    // Control loop state
    private volatile boolean running = true;
    private int cooldown = 0;
    
    public BaselineMain() {
        this.config = new Config();
        this.probe = new Probe(config.probeUrl);
        this.k8sClient = new K8sClient(config);
        
        logger.info("Baseline Controller initialized");
        
        // Add shutdown hook
        Runtime.getRuntime().addShutdownHook(new Thread(this::shutdown));
    }
    
    /**
     * Main control loop.
     */
    public void run() {
        logger.info("Starting baseline controller main loop...");
        
        while (running) {
            try {
                // Sample P95 latency
                double p95 = probe.sampleP95(config.probeRequests, config.probeTimeoutMs);
                if (p95 < 0) {
                    logger.warn("Failed to measure P95, skipping iteration");
                    sleep();
                    continue;
                }
                
                // Get current replica count
                int n = k8sClient.getReplicas();
                if (n < 0) {
                    logger.warn("Failed to get replicas, skipping iteration");
                    sleep();
                    continue;
                }
                
                // Determine action based on thresholds
                int action = 0; // Default: no change
                String actionReason = "no_change";
                
                if (cooldown > 0) {
                    cooldown--;
                    actionReason = "cooldown";
                    logger.debug("Cooldown active: {} steps remaining", cooldown);
                } else {
                    // Apply scaling rules
                    if (p95 > config.scaleUpThreshold && n < config.maxReplicas) {
                        action = 1; // Scale up
                        actionReason = "scale_up";
                    } else if (p95 < config.scaleDownThreshold && n > config.minReplicas) {
                        action = -1; // Scale down
                        actionReason = "scale_down";
                    }
                }
                
                // Apply scaling action
                int nNew = n;
                if (action != 0) {
                    nNew = n + action;
                    boolean scaled = k8sClient.setReplicas(nNew);
                    if (scaled) {
                        cooldown = 2; // Set cooldown after successful scaling
                        logger.info("Scaled from {} to {} replicas (P95={:.1f}ms)", n, nNew, p95);
                    } else {
                        logger.warn("Failed to scale to {} replicas", nNew);
                        nNew = n; // Reset if scaling failed
                        action = 0;
                        actionReason = "scale_failed";
                    }
                }
                
                // Log baseline controller step
                String timestamp = LocalDateTime.now().format(TIMESTAMP_FORMAT);
                logger.info("[BASE] {} | n={} | p95={:.1f}ms | action={} ({})", 
                        timestamp, nNew, p95, action, actionReason);
                
            } catch (Exception e) {
                logger.error("Error in baseline control loop: {}", e.getMessage(), e);
            }
            
            // Sleep until next iteration
            sleep();
        }
        
        logger.info("Baseline controller main loop stopped");
    }
    
    /**
     * Sleep for the configured interval.
     */
    private void sleep() {
        try {
            Thread.sleep(config.intervalSec * 1000L);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            logger.info("Baseline controller sleep interrupted");
            running = false;
        }
    }
    
    /**
     * Shutdown the controller gracefully.
     */
    private void shutdown() {
        logger.info("Shutting down baseline controller...");
        running = false;
        
        try {
            probe.shutdown();
            k8sClient.close();
        } catch (Exception e) {
            logger.warn("Error during baseline controller shutdown: {}", e.getMessage());
        }
        
        logger.info("Baseline controller shutdown complete");
    }
    
    /**
     * Main entry point.
     */
    public static void main(String[] args) {
        logger.info("Baseline Autoscaler Controller starting...");
        
        try {
            BaselineMain controller = new BaselineMain();
            controller.run();
        } catch (Exception e) {
            logger.error("Baseline controller failed to start: {}", e.getMessage(), e);
            System.exit(1);
        }
    }
}
