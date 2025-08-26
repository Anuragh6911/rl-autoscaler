package com.example.rlautoscaler.controller.rl;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Reward function for the RL autoscaler with tunable parameters.
 */
public class Reward {
    
    private static final Logger logger = LoggerFactory.getLogger(Reward.class);
    
    // Tunable reward parameters
    private static final double BAD_PENALTY = 6.0;      // Penalty if p95 > 250ms
    private static final double GOOD_BONUS = 2.0;       // Bonus if p95 < 200ms
    private static final double COST_PER_REPLICA = 0.2; // Cost per replica
    private static final double CHURN_PENALTY = 0.5;    // Penalty for scaling actions
    
    public Reward() {
        logger.info("Reward function initialized: BAD_PENALTY={}, GOOD_BONUS={}, COST_PER_REPLICA={}, CHURN_PENALTY={}", 
                BAD_PENALTY, GOOD_BONUS, COST_PER_REPLICA, CHURN_PENALTY);
    }
    
    /**
     * Compute reward based on P95 latency, replica count, and action taken.
     * 
     * @param p95Next observed P95 latency after action (ms)
     * @param replicasNext replica count after action
     * @param action the scaling action taken (-1, 0, +1)
     * @return computed reward
     */
    public double compute(double p95Next, int replicasNext, int action) {
        double reward = 0.0;
        
        // 1. Latency-based reward/penalty
        if (p95Next > 250) {
            reward -= BAD_PENALTY;  // Bad: high latency penalty
        } else if (p95Next < 200) {
            reward += GOOD_BONUS;   // Good: low latency bonus
        }
        // No reward/penalty for 200 <= p95 <= 250 (acceptable range)
        
        // 2. Resource cost
        reward -= replicasNext * COST_PER_REPLICA;
        
        // 3. Churn penalty for scaling actions
        if (action != QAgent.ACTION_NO_CHANGE) {
            reward -= CHURN_PENALTY;
        }
        
        logger.debug("Reward: p95={:.1f}ms, replicas={}, action={} -> reward={:.2f}", 
                p95Next, replicasNext, action, reward);
        
        return reward;
    }
}
