package com.example.rlautoscaler.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;

@SpringBootApplication
@RestController
public class ServiceApp {
    
    private static final Logger logger = LoggerFactory.getLogger(ServiceApp.class);
    private final Random random = new Random();
    
    public static void main(String[] args) {
        SpringApplication.run(ServiceApp.class, args);
    }
    
    /**
     * Simulate work by sleeping for a variable amount of time.
     * Formula: busyMs = random(5..30) + n/200
     * 
     * @param n workload parameter (default 0)
     * @return JSON response with ok status and busy time
     */
    @GetMapping("/work")
    public ResponseEntity<Map<String, Object>> work(@RequestParam(defaultValue = "0") int n) {
        try {
            // Calculate busy time: random(5..30) + n/200
            int baseLatency = 5 + random.nextInt(26); // 5 to 30 ms
            double additionalLatency = n / 200.0;
            double busyMs = baseLatency + additionalLatency;
            
            // Sleep to simulate work
            Thread.sleep((long) busyMs);
            
            // Create response
            Map<String, Object> response = new HashMap<>();
            response.put("ok", true);
            response.put("busy_ms", busyMs);
            
            logger.debug("Work completed: n={}, busy_ms={}", n, busyMs);
            
            return ResponseEntity.ok(response);
            
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            logger.error("Work interrupted", e);
            
            Map<String, Object> response = new HashMap<>();
            response.put("ok", false);
            response.put("busy_ms", 0);
            response.put("error", "interrupted");
            
            return ResponseEntity.status(500).body(response);
        } catch (Exception e) {
            logger.error("Work failed", e);
            
            Map<String, Object> response = new HashMap<>();
            response.put("ok", false);
            response.put("busy_ms", 0);
            response.put("error", e.getMessage());
            
            return ResponseEntity.status(500).body(response);
        }
    }
    
    /**
     * Simple health check endpoint.
     * 
     * @return "ok" string
     */
    @GetMapping("/health")
    public ResponseEntity<String> health() {
        return ResponseEntity.ok("ok");
    }
}
