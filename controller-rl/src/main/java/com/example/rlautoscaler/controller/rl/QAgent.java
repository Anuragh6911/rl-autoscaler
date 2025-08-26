package com.example.rlautoscaler.controller.rl;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Random;

/**
 * Tabular Q-learning agent for autoscaling decisions.
 * State: (p95Bucket, currentReplicas)
 * Actions: -1 (scale down), 0 (no change), +1 (scale up)
 */
public class QAgent {
    
    private static final Logger logger = LoggerFactory.getLogger(QAgent.class);
    
    // Actions: scale down, no change, scale up
    public static final int ACTION_SCALE_DOWN = -1;
    public static final int ACTION_NO_CHANGE = 0;
    public static final int ACTION_SCALE_UP = 1;
    public static final int[] ACTIONS = {ACTION_SCALE_DOWN, ACTION_NO_CHANGE, ACTION_SCALE_UP};
    
    private final Config config;
    private final Random random;
    private final Map<Key, Double> qTable;
    private double epsilon;
    private final double learningRate;
    private final double discountFactor;
    
    public QAgent(Config config) {
        this.config = config;
        this.random = new Random();
        this.qTable = new HashMap<>();
        this.epsilon = config.initialEpsilon;
        this.learningRate = config.learningRate;
        this.discountFactor = config.discountFactor;
        
        logger.info("Q-Agent initialized: lr={}, gamma={}, epsilon={}", 
                learningRate, discountFactor, epsilon);
    }
    
    /**
     * Convert P95 latency to bucket index.
     * Buckets: 0 if <150, 1 if <=250, else 2
     */
    public int p95Bucket(double p95Ms) {
        if (p95Ms < 150) {
            return 0;
        } else if (p95Ms <= 250) {
            return 1;
        } else {
            return 2;
        }
    }
    
    /**
     * Clip replicas to valid range.
     */
    public int clip(int replicas) {
        return Math.max(config.minReplicas, Math.min(config.maxReplicas, replicas));
    }
    
    /**
     * Get Q-value for state-action pair.
     */
    private double getQ(int p95Bucket, int replicas, int action) {
        Key key = new Key(p95Bucket, replicas, action);
        return qTable.getOrDefault(key, 0.0);
    }
    
    /**
     * Set Q-value for state-action pair.
     */
    private void setQ(int p95Bucket, int replicas, int action, double value) {
        Key key = new Key(p95Bucket, replicas, action);
        qTable.put(key, value);
    }
    
    /**
     * Select action using epsilon-greedy policy.
     */
    public int act(double p95Ms, int currentReplicas) {
        int bucket = p95Bucket(p95Ms);
        
        // Epsilon-greedy action selection
        if (random.nextDouble() < epsilon) {
            // Explore: random action
            int action = ACTIONS[random.nextInt(ACTIONS.length)];
            logger.debug("Explore: bucket={}, replicas={}, action={}, eps={:.3f}", 
                    bucket, currentReplicas, action, epsilon);
            return action;
        } else {
            // Exploit: best known action
            int bestAction = ACTION_NO_CHANGE;
            double bestQValue = Double.NEGATIVE_INFINITY;
            
            for (int action : ACTIONS) {
                double qValue = getQ(bucket, currentReplicas, action);
                if (qValue > bestQValue) {
                    bestQValue = qValue;
                    bestAction = action;
                }
            }
            
            logger.debug("Exploit: bucket={}, replicas={}, action={}, Q={:.3f}", 
                    bucket, currentReplicas, bestAction, bestQValue);
            return bestAction;
        }
    }
    
    /**
     * Learn from experience using Q-learning update rule.
     * Q(s,a) = (1-α)Q(s,a) + α*(r + γ max_a' Q(s',a'))
     */
    public void learn(double p95Ms, int replicas, int action, double reward, 
                     double nextP95Ms, int nextReplicas) {
        
        int bucket = p95Bucket(p95Ms);
        int nextBucket = p95Bucket(nextP95Ms);
        
        // Current Q-value
        double currentQ = getQ(bucket, replicas, action);
        
        // Max Q-value for next state
        double maxNextQ = Double.NEGATIVE_INFINITY;
        for (int nextAction : ACTIONS) {
            double nextQ = getQ(nextBucket, nextReplicas, nextAction);
            maxNextQ = Math.max(maxNextQ, nextQ);
        }
        if (maxNextQ == Double.NEGATIVE_INFINITY) {
            maxNextQ = 0.0; // No experience with next state yet
        }
        
        // Q-learning update: Q(s,a) = (1-α)Q(s,a) + α*(r + γ*max(Q(s',a')))
        double target = reward + discountFactor * maxNextQ;
        double newQ = (1 - learningRate) * currentQ + learningRate * target;
        
        setQ(bucket, replicas, action, newQ);
        
        logger.debug("Learn: s=({},{}) a={} r={:.2f} s'=({},{}) Q: {:.3f}->{:.3f}", 
                bucket, replicas, action, reward, nextBucket, nextReplicas, currentQ, newQ);
    }
    
    /**
     * Decay epsilon by factor, with floor.
     */
    public void decayEps(double factor, double floor) {
        epsilon = Math.max(floor, epsilon * factor);
    }
    
    /**
     * Decay epsilon with default parameters.
     */
    public void decayEps() {
        decayEps(0.999, 0.05);
    }
    
    /**
     * Get current epsilon value.
     */
    public double getEpsilon() {
        return epsilon;
    }
    
    /**
     * Get Q-table size for monitoring.
     */
    public int getQTableSize() {
        return qTable.size();
    }
    
    /**
     * Log Q-table statistics.
     */
    public void logStats() {
        logger.info("Q-Agent stats: epsilon={:.3f}, qTable size={}", epsilon, qTable.size());
        
        // Log some Q-values for debugging
        if (logger.isDebugEnabled() && !qTable.isEmpty()) {
            logger.debug("Sample Q-values:");
            qTable.entrySet().stream()
                    .limit(10)
                    .forEach(entry -> logger.debug("  {}: {:.3f}", entry.getKey(), entry.getValue()));
        }
    }
    
    /**
     * Key class for Q-table entries.
     */
    private static class Key {
        final int p95Bucket;
        final int replicas;
        final int action;
        
        Key(int p95Bucket, int replicas, int action) {
            this.p95Bucket = p95Bucket;
            this.replicas = replicas;
            this.action = action;
        }
        
        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (o == null || getClass() != o.getClass()) return false;
            Key key = (Key) o;
            return p95Bucket == key.p95Bucket && 
                   replicas == key.replicas && 
                   action == key.action;
        }
        
        @Override
        public int hashCode() {
            return Objects.hash(p95Bucket, replicas, action);
        }
        
        @Override
        public String toString() {
            return String.format("(%d,%d,%d)", p95Bucket, replicas, action);
        }
    }
}
