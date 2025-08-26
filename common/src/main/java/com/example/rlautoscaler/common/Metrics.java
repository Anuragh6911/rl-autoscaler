package com.example.rlautoscaler.common;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Rolling window metrics for tracking latency and error statistics.
 * Thread-safe implementation that maintains the last N measurements.
 */
public class Metrics {
    private static final int DEFAULT_WINDOW_SIZE = 5000;
    private final int windowSize;
    private final List<Double> latencies;
    private final List<Boolean> errorFlags;
    private final ReadWriteLock lock = new ReentrantReadWriteLock();
    private int currentIndex = 0;
    private boolean bufferFull = false;
    
    public Metrics() {
        this(DEFAULT_WINDOW_SIZE);
    }
    
    public Metrics(int windowSize) {
        this.windowSize = windowSize;
        this.latencies = new ArrayList<>(Collections.nCopies(windowSize, 0.0));
        this.errorFlags = new ArrayList<>(Collections.nCopies(windowSize, false));
    }
    
    /**
     * Record a new measurement.
     * 
     * @param latencyMs the latency in milliseconds
     * @param ok true if the request was successful, false if it was an error
     */
    public void record(double latencyMs, boolean ok) {
        lock.writeLock().lock();
        try {
            latencies.set(currentIndex, latencyMs);
            errorFlags.set(currentIndex, !ok);
            
            currentIndex = (currentIndex + 1) % windowSize;
            if (currentIndex == 0) {
                bufferFull = true;
            }
        } finally {
            lock.writeLock().unlock();
        }
    }
    
    /**
     * Calculate the 95th percentile latency from current measurements.
     * 
     * @return p95 latency in milliseconds, or 0.0 if no measurements
     */
    public double p95() {
        lock.readLock().lock();
        try {
            int count = count();
            if (count == 0) {
                return 0.0;
            }
            
            // Create a copy of valid latencies and sort
            List<Double> validLatencies = new ArrayList<>();
            int endIndex = bufferFull ? windowSize : currentIndex;
            
            for (int i = 0; i < endIndex; i++) {
                validLatencies.add(latencies.get(i));
            }
            
            Collections.sort(validLatencies);
            
            // Calculate 95th percentile index
            int p95Index = (int) Math.ceil(0.95 * validLatencies.size()) - 1;
            p95Index = Math.max(0, Math.min(p95Index, validLatencies.size() - 1));
            
            return validLatencies.get(p95Index);
        } finally {
            lock.readLock().unlock();
        }
    }
    
    /**
     * Calculate the average latency from current measurements.
     * 
     * @return average latency in milliseconds, or 0.0 if no measurements
     */
    public double avg() {
        lock.readLock().lock();
        try {
            int count = count();
            if (count == 0) {
                return 0.0;
            }
            
            double sum = 0.0;
            int endIndex = bufferFull ? windowSize : currentIndex;
            
            for (int i = 0; i < endIndex; i++) {
                sum += latencies.get(i);
            }
            
            return sum / count;
        } finally {
            lock.readLock().unlock();
        }
    }
    
    /**
     * Calculate the error rate from current measurements.
     * 
     * @return error rate as a fraction between 0.0 and 1.0
     */
    public double errorRate() {
        lock.readLock().lock();
        try {
            int count = count();
            if (count == 0) {
                return 0.0;
            }
            
            int errorCount = 0;
            int endIndex = bufferFull ? windowSize : currentIndex;
            
            for (int i = 0; i < endIndex; i++) {
                if (errorFlags.get(i)) {
                    errorCount++;
                }
            }
            
            return (double) errorCount / count;
        } finally {
            lock.readLock().unlock();
        }
    }
    
    /**
     * Get the current number of measurements in the window.
     * 
     * @return number of measurements
     */
    public int count() {
        lock.readLock().lock();
        try {
            return bufferFull ? windowSize : currentIndex;
        } finally {
            lock.readLock().unlock();
        }
    }
    
    /**
     * Clear all measurements.
     */
    public void clear() {
        lock.writeLock().lock();
        try {
            currentIndex = 0;
            bufferFull = false;
            Collections.fill(latencies, 0.0);
            Collections.fill(errorFlags, false);
        } finally {
            lock.writeLock().unlock();
        }
    }
    
    /**
     * Get a snapshot of current metrics for debugging.
     * 
     * @return formatted string with current metrics
     */
    public String snapshot() {
        lock.readLock().lock();
        try {
            return String.format("Metrics[count=%d, avg=%.2fms, p95=%.2fms, errorRate=%.3f]",
                    count(), avg(), p95(), errorRate());
        } finally {
            lock.readLock().unlock();
        }
    }
}
