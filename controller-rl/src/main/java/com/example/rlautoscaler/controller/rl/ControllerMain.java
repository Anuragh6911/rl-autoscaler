package com.example.rlautoscaler.controller.rl;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.FileWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * Main RL controller that implements the specified control loop.
 */
public class ControllerMain {
    
    private static final Logger logger = LoggerFactory.getLogger(ControllerMain.class);
    private static final DateTimeFormatter TIMESTAMP_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter CSV_TIMESTAMP_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");
    
    private final Config config;
    private final QAgent agent;
    private final Reward reward;
    private final Probe probe;
    private final K8sClient k8sClient;
    
    // CSV logging
    private final Path csvLogPath;
    private FileWriter csvWriter;
    
    // Control loop state
    private volatile boolean running = true;
    private int cooldown = 0;
    private int emergencyCounter = 0; // Count consecutive high P95 readings
    
    public ControllerMain() {
        // Read config from environment variables
        this.config = new Config();
        
        // Initialize components with specified parameters
        this.agent = new QAgent(config);
        this.reward = new Reward();
        this.probe = new Probe(config.probeUrl);
        this.k8sClient = new K8sClient(config);
        
        // Initialize CSV logging
        this.csvLogPath = Paths.get("/var/log/rl/steps.csv");
        initializeCsvLogging();
        
        logger.info("RL Controller initialized with α={}, γ={}, ε={}", 
                config.learningRate, config.discountFactor, config.initialEpsilon);
        
        // Add shutdown hook
        Runtime.getRuntime().addShutdownHook(new Thread(this::shutdown));
    }
    
    /**
     * Initialize CSV logging with header.
     */
    private void initializeCsvLogging() {
        try {
            // Create directory if it doesn't exist
            Files.createDirectories(csvLogPath.getParent());
            
            // Initialize CSV writer
            csvWriter = new FileWriter(csvLogPath.toFile(), true); // Append mode
            
            // Write header if file is empty
            if (Files.size(csvLogPath) == 0) {
                csvWriter.write("ts,p95,p95_next,n,action,n_next,reward,eps\n");
                csvWriter.flush();
                logger.info("CSV log initialized: {}", csvLogPath);
            } else {
                logger.info("CSV log exists, appending to: {}", csvLogPath);
            }
            
        } catch (IOException e) {
            logger.error("Failed to initialize CSV logging: {}", e.getMessage());
            csvWriter = null; // Disable CSV logging on error
        }
    }
    
    /**
     * Log a step to CSV file.
     */
    private void logStepToCsv(String timestamp, double p95, double p95Next, int n, int action, int nNext, double rewardValue, double eps) {
        if (csvWriter == null) {
            return; // CSV logging disabled
        }
        
        try {
            // Format: ts,p95,p95_next,n,action,n_next,reward,eps
            csvWriter.write(String.format("%s,%.2f,%.2f,%d,%d,%d,%.3f,%.4f\n",
                    timestamp, p95, p95Next, n, action, nNext, rewardValue, eps));
            csvWriter.flush(); // Ensure data is written immediately
            
        } catch (IOException e) {
            logger.warn("Failed to write CSV log entry: {}", e.getMessage());
        }
    }
    
    /**
     * Main control loop.
     */
    public void run() {
        logger.info("Starting RL controller main loop...");
        
        while (running) {
            try {
                // 1) p95 = Probe.sampleP95(samples=150, timeout=2000ms)
                double p95 = probe.sampleP95(150, 2000);
                if (p95 < 0) {
                    logger.warn("Failed to measure P95, skipping iteration");
                    sleep();
                    continue;
                }
                
                // 2) n = getReplicas()
                int n = k8sClient.getReplicas();
                if (n < 0) {
                    logger.warn("Failed to get replicas, skipping iteration");
                    sleep();
                    continue;
                }
                
                // 3) action = (cooldown>0 ? 0 : agent.act(p95,n))
                int action;
                if (cooldown > 0) {
                    action = QAgent.ACTION_NO_CHANGE;
                    cooldown--;
                    logger.debug("Cooldown active: {} steps remaining", cooldown);
                } else {
                    action = agent.act(p95, n);
                }
                
                // 4) nNew = clip(n + action, MIN, MAX)
                int nNew = agent.clip(n + action);
                
                // 5) If nNew!=n -> setReplicas(nNew); cooldown=2
                if (nNew != n) {
                    boolean scaled = k8sClient.setReplicas(nNew);
                    if (scaled) {
                        cooldown = 2;
                        logger.info("Scaled from {} to {} replicas, cooldown=2", n, nNew);
                    } else {
                        logger.warn("Failed to scale to {} replicas", nNew);
                    }
                }
                
                // 6) sleep(INTERVAL)
                sleep();
                
                // 7) p95Next = Probe.sampleP95(150, 2000)
                double p95Next = probe.sampleP95(150, 2000);
                if (p95Next < 0) {
                    logger.warn("Failed to measure P95Next, skipping learning");
                    continue;
                }
                
                // 8) nNext = getReplicas()
                int nNext = k8sClient.getReplicas();
                if (nNext < 0) {
                    logger.warn("Failed to get replicas after action, skipping learning");
                    continue;
                }
                
                // 9) Emergency scaling check
                if (p95Next > 1000) {
                    emergencyCounter++;
                    logger.warn("High P95 detected: {:.1f}ms (count: {})", p95Next, emergencyCounter);
                    
                    if (emergencyCounter >= 2) {
                        int emergencyReplicas = Math.max(nNext, 4);
                        if (emergencyReplicas > nNext) {
                            boolean emergencyScaled = k8sClient.setReplicas(emergencyReplicas);
                            if (emergencyScaled) {
                                cooldown = 2;
                                nNext = emergencyReplicas; // Update for reward calculation
                                logger.warn("EMERGENCY SCALING: {} -> {} replicas due to P95={:.1f}ms", 
                                        nNext, emergencyReplicas, p95Next);
                            }
                        }
                        emergencyCounter = 0; // Reset after emergency action
                    }
                } else {
                    emergencyCounter = 0; // Reset counter if P95 is acceptable
                }
                
                // 10) r = Reward.compute(p95Next, nNext, action)
                double r = reward.compute(p95Next, nNext, action);
                
                // 11) agent.learn(...); agent.decayEps(0.999, 0.05)
                agent.learn(p95, n, action, r, p95Next, nNext);
                agent.decayEps(0.999, 0.05);
                
                // 12) Log one line: timestamp, p95, p95Next, n->nNext, action, reward, eps
                String timestamp = LocalDateTime.now().format(TIMESTAMP_FORMAT);
                String csvTimestamp = LocalDateTime.now().format(CSV_TIMESTAMP_FORMAT);
                
                logger.info("STEP: {} | P95: {:.1f}->{:.1f}ms | Replicas: {}->{} | Action: {} | Reward: {:.2f} | Eps: {:.3f}",
                        timestamp, p95, p95Next, n, nNext, action, r, agent.getEpsilon());
                
                // 13) Log to CSV: ts,p95,p95_next,n,action,n_next,reward,eps
                logStepToCsv(csvTimestamp, p95, p95Next, n, action, nNext, r, agent.getEpsilon());
                
            } catch (Exception e) {
                logger.error("Error in control loop: {}", e.getMessage(), e);
                sleep(); // Continue after error
            }
        }
        
        logger.info("RL controller main loop stopped");
    }
    
    /**
     * Sleep for the configured interval.
     */
    private void sleep() {
        try {
            Thread.sleep(config.intervalSec * 1000L);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            logger.info("Controller sleep interrupted");
            running = false;
        }
    }
    
    /**
     * Shutdown the controller gracefully.
     */
    private void shutdown() {
        logger.info("Shutting down RL controller...");
        running = false;
        
        try {
            // Close CSV writer
            if (csvWriter != null) {
                csvWriter.close();
                logger.info("CSV log closed: {}", csvLogPath);
            }
            
            probe.shutdown();
            k8sClient.close();
        } catch (Exception e) {
            logger.warn("Error during shutdown: {}", e.getMessage());
        }
        
        logger.info("RL controller shutdown complete");
    }
    
    /**
     * Main entry point.
     */
    public static void main(String[] args) {
        logger.info("RL Autoscaler Controller starting...");
        
        try {
            ControllerMain controller = new ControllerMain();
            controller.run();
        } catch (Exception e) {
            logger.error("Controller failed to start: {}", e.getMessage(), e);
            System.exit(1);
        }
    }
}
