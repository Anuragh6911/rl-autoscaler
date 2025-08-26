package com.example.rlautoscaler.controller.baseline;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Configuration class for baseline controller that reads environment variables.
 */
public class Config {
    
    private static final Logger logger = LoggerFactory.getLogger(Config.class);
    
    public final int minReplicas;
    public final int maxReplicas;
    public final int intervalSec;
    public final String namespace;
    public final String deployment;
    public final String probeUrl;
    
    // Probing parameters
    public final int probeRequests;
    public final int probeTimeoutMs;
    
    // Baseline thresholds
    public final double scaleUpThreshold;
    public final double scaleDownThreshold;
    
    public Config() {
        // Core configuration
        this.minReplicas = getEnvInt("MIN_REPLICAS", 1);
        this.maxReplicas = getEnvInt("MAX_REPLICAS", 6);
        this.intervalSec = getEnvInt("INTERVAL_SEC", 5);
        this.namespace = getEnvString("NAMESPACE", "rl-auto");
        this.deployment = getEnvString("DEPLOYMENT", "work-deploy");
        this.probeUrl = getEnvString("PROBE_URL", "http://work-svc.rl-auto.svc.cluster.local/work?n=1500");
        
        // Probing parameters
        this.probeRequests = getEnvInt("PROBE_REQUESTS", 150);
        this.probeTimeoutMs = getEnvInt("PROBE_TIMEOUT_MS", 2000);
        
        // Baseline thresholds
        this.scaleUpThreshold = getEnvDouble("SCALE_UP_THRESHOLD", 250.0);
        this.scaleDownThreshold = getEnvDouble("SCALE_DOWN_THRESHOLD", 120.0);
        
        logConfiguration();
    }
    
    private String getEnvString(String key, String defaultValue) {
        String value = System.getenv(key);
        return value != null ? value : defaultValue;
    }
    
    private int getEnvInt(String key, int defaultValue) {
        String value = System.getenv(key);
        if (value != null) {
            try {
                return Integer.parseInt(value);
            } catch (NumberFormatException e) {
                logger.warn("Invalid integer value for {}: {}, using default: {}", key, value, defaultValue);
            }
        }
        return defaultValue;
    }
    
    private double getEnvDouble(String key, double defaultValue) {
        String value = System.getenv(key);
        if (value != null) {
            try {
                return Double.parseDouble(value);
            } catch (NumberFormatException e) {
                logger.warn("Invalid double value for {}: {}, using default: {}", key, value, defaultValue);
            }
        }
        return defaultValue;
    }
    
    private void logConfiguration() {
        logger.info("Baseline Controller Configuration:");
        logger.info("  Replicas: {} - {}", minReplicas, maxReplicas);
        logger.info("  Interval: {}s", intervalSec);
        logger.info("  Namespace: {}", namespace);
        logger.info("  Deployment: {}", deployment);
        logger.info("  Probe URL: {}", probeUrl);
        logger.info("  Scale Up Threshold: {}ms", scaleUpThreshold);
        logger.info("  Scale Down Threshold: {}ms", scaleDownThreshold);
        logger.info("  Probe Requests: {}", probeRequests);
    }
}
