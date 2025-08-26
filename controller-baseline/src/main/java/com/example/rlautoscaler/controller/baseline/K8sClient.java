package com.example.rlautoscaler.controller.baseline;

import io.fabric8.kubernetes.api.model.apps.Deployment;
import io.fabric8.kubernetes.api.model.apps.DeploymentSpec;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Kubernetes client wrapper for baseline controller deployment scaling operations.
 */
public class K8sClient {
    
    private static final Logger logger = LoggerFactory.getLogger(K8sClient.class);
    
    private final Config config;
    private final KubernetesClient client;
    
    public K8sClient(Config config) {
        this.config = config;
        this.client = new KubernetesClientBuilder().build();
        
        logger.info("Baseline K8s client initialized for namespace: {}, deployment: {}", 
                config.namespace, config.deployment);
    }
    
    /**
     * Get current replica count for the target deployment.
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
     */
    public boolean setReplicas(int replicas) {
        if (replicas < config.minReplicas || replicas > config.maxReplicas) {
            logger.warn("Replica count {} is outside allowed range [{}, {}]", 
                    replicas, config.minReplicas, config.maxReplicas);
            return false;
        }
        
        try {
            logger.info("Scaling deployment {}/{} to {} replicas", 
                    config.namespace, config.deployment, replicas);
            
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
     * Close the Kubernetes client.
     */
    public void close() {
        if (client != null) {
            client.close();
            logger.info("Baseline K8s client closed");
        }
    }
}
