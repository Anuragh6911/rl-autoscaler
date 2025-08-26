package com.example.rlautoscaler.controller.rl;

import io.fabric8.kubernetes.api.model.apps.Deployment;
import io.fabric8.kubernetes.api.model.apps.DeploymentSpec;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Kubernetes client wrapper for deployment scaling operations.
 * Uses Fabric8 client to interact with the Kubernetes API.
 */
public class K8sClient {
    
    private static final Logger logger = LoggerFactory.getLogger(K8sClient.class);
    
    private final Config config;
    private final KubernetesClient client;
    
    public K8sClient(Config config) {
        this.config = config;
        this.client = new KubernetesClientBuilder().build();
        
        logger.info("K8s client initialized for namespace: {}, deployment: {}", 
                config.namespace, config.deployment);
        
        // Verify connection and permissions
        try {
            String version = client.getKubernetesVersion().getGitVersion();
            logger.info("Connected to Kubernetes cluster version: {}", version);
        } catch (Exception e) {
            logger.warn("Could not retrieve cluster version: {}", e.getMessage());
        }
    }
    
    /**
     * Get current replica count for the target deployment.
     * 
     * @return current replica count, or -1 if deployment not found or error
     */
    public int getReplicas() {
        try {
            Deployment deployment = client.apps().deployments()
                    .inNamespace(config.namespace)
                    .withName(config.deployment)
                    .get();
            
            if (deployment == null) {
                logger.error("Deployment not found: {}/{}", config.namespace, config.deployment);
                return -1;
            }
            
            DeploymentSpec spec = deployment.getSpec();
            if (spec == null || spec.getReplicas() == null) {
                logger.warn("Deployment spec or replicas is null");
                return -1;
            }
            
            int replicas = spec.getReplicas();
            logger.debug("Current replicas: {}", replicas);
            return replicas;
            
        } catch (Exception e) {
            logger.error("Failed to get replicas: {}", e.getMessage());
            return -1;
        }
    }
    
    /**
     * Set replica count for the target deployment.
     * 
     * @param replicas desired replica count
     * @return true if successful, false otherwise
     */
    public boolean setReplicas(int replicas) {
        // Validate replica count
        if (replicas < config.minReplicas || replicas > config.maxReplicas) {
            logger.warn("Replica count {} is outside allowed range [{}, {}]", 
                    replicas, config.minReplicas, config.maxReplicas);
            return false;
        }
        
        try {
            logger.info("Scaling deployment {}/{} to {} replicas", 
                    config.namespace, config.deployment, replicas);
            
            // Use the scale subresource for atomic scaling
            client.apps().deployments()
                    .inNamespace(config.namespace)
                    .withName(config.deployment)
                    .scale(replicas);
            
            logger.info("Successfully scaled to {} replicas", replicas);
            return true;
            
        } catch (Exception e) {
            logger.error("Failed to scale deployment: {}", e.getMessage());
            return false;
        }
    }
    
    /**
     * Get deployment status information.
     * 
     * @return deployment status summary, or null if error
     */
    public DeploymentStatus getStatus() {
        try {
            Deployment deployment = client.apps().deployments()
                    .inNamespace(config.namespace)
                    .withName(config.deployment)
                    .get();
            
            if (deployment == null) {
                return null;
            }
            
            DeploymentStatus status = new DeploymentStatus();
            
            if (deployment.getSpec() != null) {
                status.desiredReplicas = deployment.getSpec().getReplicas() != null ? 
                        deployment.getSpec().getReplicas() : 0;
            }
            
            if (deployment.getStatus() != null) {
                status.readyReplicas = deployment.getStatus().getReadyReplicas() != null ? 
                        deployment.getStatus().getReadyReplicas() : 0;
                status.availableReplicas = deployment.getStatus().getAvailableReplicas() != null ? 
                        deployment.getStatus().getAvailableReplicas() : 0;
                status.updatedReplicas = deployment.getStatus().getUpdatedReplicas() != null ? 
                        deployment.getStatus().getUpdatedReplicas() : 0;
            }
            
            return status;
            
        } catch (Exception e) {
            logger.error("Failed to get deployment status: {}", e.getMessage());
            return null;
        }
    }
    
    /**
     * Wait for deployment to be ready after scaling.
     * 
     * @param timeoutSeconds maximum time to wait
     * @return true if deployment is ready, false if timeout or error
     */
    public boolean waitForReady(int timeoutSeconds) {
        try {
            logger.debug("Waiting for deployment to be ready (timeout: {}s)", timeoutSeconds);
            
            client.apps().deployments()
                    .inNamespace(config.namespace)
                    .withName(config.deployment)
                    .waitUntilReady(timeoutSeconds, java.util.concurrent.TimeUnit.SECONDS);
            
            logger.debug("Deployment is ready");
            return true;
            
        } catch (Exception e) {
            logger.warn("Deployment not ready within {}s: {}", timeoutSeconds, e.getMessage());
            return false;
        }
    }
    
    /**
     * Close the Kubernetes client.
     */
    public void close() {
        if (client != null) {
            client.close();
            logger.info("K8s client closed");
        }
    }
    
    /**
     * Deployment status information.
     */
    public static class DeploymentStatus {
        public int desiredReplicas = 0;
        public int readyReplicas = 0;
        public int availableReplicas = 0;
        public int updatedReplicas = 0;
        
        @Override
        public String toString() {
            return String.format("DeploymentStatus[desired=%d, ready=%d, available=%d, updated=%d]",
                    desiredReplicas, readyReplicas, availableReplicas, updatedReplicas);
        }
        
        public boolean isReady() {
            return readyReplicas == desiredReplicas && availableReplicas == desiredReplicas;
        }
    }
}
