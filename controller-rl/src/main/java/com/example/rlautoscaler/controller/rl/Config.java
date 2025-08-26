package com.example.rlautoscaler.controller.rl;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Configuration class that reads environment variables with sensible defaults.
 */
public class Config {
    
    private static final Logger logger = LoggerFactory.getLogger(Config.class);
    
    public final double targetP95;
    public final int minReplicas;
    public final int maxReplicas;
    public final int intervalSec;
    public final String namespace;
    public final String deployment;
    public final String probeUrl;
    
    // Q-learning parameters
    public final double learningRate;
    public final double discountFactor;
    public final double initialEpsilon;
    public final double epsilonDecay;
    public final double minEpsilon;
    
    // Probing parameters
    public final int probeRequests;
    public final int probeTimeoutMs;
    
    public Config() {
        // Core configuration
        this.targetP95 = getEnvDouble("TARGET_P95", 200.0);
        this.minReplicas = getEnvInt("MIN_REPLICAS", 1);
        this.maxReplicas = getEnvInt("MAX_REPLICAS", 6);
        this.intervalSec = getEnvInt("INTERVAL_SEC", 5);
        this.namespace = getEnvString("NAMESPACE", "rl-auto");
        this.deployment = getEnvString("DEPLOYMENT", "work-deploy");
        this.probeUrl = getEnvString("PROBE_URL", "http://work-svc.rl-auto.svc.cluster.local/work?n=1500");
        
        // Q-learning parameters
        this.learningRate = getEnvDouble("LEARNING_RATE", 0.1);
        this.discountFactor = getEnvDouble("DISCOUNT_FACTOR", 0.9);
        this.initialEpsilon = getEnvDouble("INITIAL_EPSILON", 0.3);
        this.epsilonDecay = getEnvDouble("EPSILON_DECAY", 0.995);
        this.minEpsilon = getEnvDouble("MIN_EPSILON", 0.05);
        
        // Probing parameters
        this.probeRequests = getEnvInt("PROBE_REQUESTS", 10);
        this.probeTimeoutMs = getEnvInt("PROBE_TIMEOUT_MS", 2000);
        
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
        logger.info("RL Controller Configuration:");
        logger.info("  Target P95: {}ms", targetP95);
        logger.info("  Replicas: {} - {}", minReplicas, maxReplicas);
        logger.info("  Interval: {}s", intervalSec);
        logger.info("  Namespace: {}", namespace);
        logger.info("  Deployment: {}", deployment);
        logger.info("  Probe URL: {}", probeUrl);
        logger.info("  Learning Rate: {}", learningRate);
        logger.info("  Discount Factor: {}", discountFactor);
        logger.info("  Epsilon: {} -> {} (decay: {})", initialEpsilon, minEpsilon, epsilonDecay);
        logger.info("  Probe Requests: {}", probeRequests);
    }
}
