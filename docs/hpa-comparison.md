# HPA Comparison Guide

This guide shows how to run a separate HPA-based autoscaling experiment alongside or instead of the RL/baseline controllers for performance comparison.

## Overview

The HPA (Horizontal Pod Autoscaler) comparison setup includes:

- **work-deploy-hpa**: Duplicate workload deployment (separate from RL experiment)
- **work-svc-hpa**: Dedicated service for HPA workload
- **work-hpa**: HorizontalPodAutoscaler targeting CPU 70% utilization
- **loadgen-hpa**: Load generator targeting the HPA workload

This setup allows you to compare three autoscaling approaches:
1. **RL Controller**: Q-learning based on P95 latency
2. **Baseline Controller**: Threshold-based on P95 latency  
3. **HPA**: CPU utilization-based (Kubernetes native)

## HPA Configuration

### Scaling Metrics
- **Target**: CPU utilization 70%
- **Min Replicas**: 1
- **Max Replicas**: 6

### Scaling Behavior
- **Scale Up**: 
  - Stabilization: 30 seconds
  - Max 100% increase every 15s OR 2 pods every 60s
- **Scale Down**:
  - Stabilization: 60 seconds  
  - Max 50% decrease every 60s

## Prerequisites

Ensure you have the base setup completed:

```bash
# 1. Create kind cluster
kind create cluster --name rl --config kind.yaml

# 2. Build and load images
./scripts/dev-build-apply.sh
```

## Running HPA Comparison

### Option 1: HPA Only (Clean Comparison)

Deploy only the HPA-based autoscaling:

```bash
# Deploy HPA workload and autoscaler
kubectl apply -f k8s/hpa-comparison.yaml

# Verify HPA is working
kubectl get hpa -n rl-auto
kubectl describe hpa work-hpa -n rl-auto

# Monitor HPA decisions
watch kubectl get hpa,pods -l app=work-hpa -n rl-auto
```

### Option 2: Side-by-Side Comparison

Run HPA alongside RL/baseline controllers (different workloads):

```bash
# Deploy base workload and RL controller
./scripts/dev-run-rl.sh

# Deploy HPA workload in parallel
kubectl apply -f k8s/hpa-comparison.yaml

# Monitor both workloads
watch kubectl get pods -n rl-auto
```

### Option 3: Sequential Comparison

Run each autoscaler for the same duration on the same workload:

```bash
# 1. Run RL controller for 30 minutes
./scripts/dev-run-rl.sh
# ... collect data ...
kubectl delete -f k8s/controller-rl.yaml -n rl-auto

# 2. Run baseline controller for 30 minutes  
./scripts/dev-run-baseline.sh
# ... collect data ...
kubectl delete -f k8s/controller-baseline.yaml -n rl-auto

# 3. Run HPA for 30 minutes
kubectl apply -f k8s/hpa-comparison.yaml
# ... collect data ...
```

## Monitoring HPA

### Check HPA Status

```bash
# View HPA status
kubectl get hpa -n rl-auto

# Detailed HPA information
kubectl describe hpa work-hpa -n rl-auto

# Watch HPA and pods together
watch kubectl get hpa,pods -l app=work-hpa -n rl-auto
```

### Monitor Scaling Decisions

```bash
# Watch HPA scaling events
kubectl get events -n rl-auto --field-selector involvedObject.name=work-hpa -w

# Monitor CPU utilization
kubectl top pods -l app=work-hpa -n rl-auto

# Monitor load generator
kubectl logs -f deployment/loadgen-hpa -n rl-auto
```

### Sample HPA Output

```bash
$ kubectl get hpa -n rl-auto
NAME       REFERENCE                    TARGETS   MINPODS   MAXPODS   REPLICAS   AGE
work-hpa   Deployment/work-deploy-hpa   45%/70%   1         6         2          5m

$ kubectl describe hpa work-hpa -n rl-auto
Name:                                                  work-hpa
Namespace:                                             rl-auto
Labels:                                                app=work-hpa
CreationTimestamp:                                     Sun, 25 Aug 2025 05:00:00 +0000
Reference:                                             Deployment/work-deploy-hpa
Metrics:                                               ( current / target )
  resource cpu on pods  (as a percentage of request):  45% (45m) / 70%
Min replicas:                                          1
Max replicas:                                          6
Deployment pods:                                       2 current / 2 desired
Conditions:
  Type            Status  Reason              Message
  ----            ------  ------              -------
  AbleToScale     True    ReadyForNewScale    recommended size matches current size
  ScalingActive   True    ValidMetricFound    the HPA was able to successfully calculate a replica count from cpu resource utilization (percentage of request)
  ScalingLimited  False   DesiredWithinRange  the desired count is within the acceptable range
Events:
  Type    Reason             Age   From                       Message
  ----    ------             ----  ----                       -------
  Normal  SuccessfulRescale  2m    horizontal-pod-autoscaler  New size: 2; reason: cpu resource utilization (percentage of request) above target
```

## Avoiding Conflicts

### Resource Isolation

The HPA comparison uses separate resources to avoid conflicts:

- **Deployments**: `work-deploy` (RL/baseline) vs `work-deploy-hpa` (HPA)
- **Services**: `work-svc` vs `work-svc-hpa`
- **Load Generators**: `loadgen` vs `loadgen-hpa`
- **Labels**: `app=work` vs `app=work-hpa`

### Running Simultaneously

You can run all three approaches simultaneously:

```bash
# Check all autoscaling workloads
kubectl get deployments,hpa -n rl-auto

# Monitor all workloads
watch kubectl get pods -n rl-auto

# Compare resource usage
kubectl top pods -n rl-auto
```

### Clean Separation Commands

```bash
# RL/Baseline workload only
kubectl get pods -l app=work -n rl-auto

# HPA workload only  
kubectl get pods -l app=work-hpa -n rl-auto

# All workloads
kubectl get pods -n rl-auto
```

## Data Collection

### HPA Metrics

HPA doesn't provide CSV logging like the RL controller, but you can collect metrics:

```bash
# Create monitoring script for HPA
cat > monitor-hpa.sh << 'EOF'
#!/bin/bash
echo "timestamp,cpu_percent,target_percent,current_replicas,desired_replicas"
while true; do
    timestamp=$(date '+%Y-%m-%d %H:%M:%S')
    hpa_data=$(kubectl get hpa work-hpa -n rl-auto -o jsonpath='{.status.currentMetrics[0].resource.current.averageUtilization},{.spec.metrics[0].resource.target.averageUtilization},{.status.currentReplicas},{.status.desiredReplicas}')
    echo "${timestamp},${hpa_data}"
    sleep 5
done
EOF

chmod +x monitor-hpa.sh
./monitor-hpa.sh > hpa-metrics.csv
```

### Comparison Analysis

```bash
# Collect RL data
./scripts/collect-logs.sh

# Collect HPA data (manual monitoring)
./monitor-hpa.sh > artifacts/hpa-metrics.csv &

# Compare after experiment
echo "RL Controller Results:"
awk -F',' 'NR>1 {sum+=$3; count++} END {print "Avg P95:", sum/count}' artifacts/rl_steps_latest.csv

echo "HPA Results:"
awk -F',' 'NR>1 {sum+=$2; count++} END {print "Avg CPU:", sum/count "%"}' artifacts/hpa-metrics.csv
```

## Performance Comparison

### Key Differences

| Aspect | RL Controller | Baseline Controller | HPA |
|--------|---------------|-------------------|-----|
| **Metric** | P95 Latency | P95 Latency | CPU Utilization |
| **Learning** | Adaptive | Static Rules | Static Rules |
| **Response Time** | ~10s (2 probes) | ~10s (2 probes) | ~15-60s (CPU metrics) |
| **Stability** | Learns stability | Fixed cooldown | Configurable behavior |
| **Overhead** | Active probing | Active probing | Metrics server |

### Expected Behavior

**HPA Characteristics:**
- **Reactive**: Responds to CPU load after it occurs
- **Stable**: Well-tested Kubernetes native solution
- **Predictable**: Clear scaling rules based on resource utilization
- **Delayed**: CPU metrics have inherent lag vs direct latency measurement

**RL vs HPA:**
- **RL**: Should respond faster to latency spikes
- **HPA**: Should be more stable and predictable
- **RL**: May learn to anticipate load patterns
- **HPA**: Purely reactive to current CPU usage

## Cleanup

### Remove HPA Resources Only

```bash
kubectl delete -f k8s/hpa-comparison.yaml -n rl-auto
```

### Remove All Resources

```bash
# Delete entire cluster
kind delete cluster --name rl
```

## Troubleshooting

### HPA Not Scaling

```bash
# Check metrics server
kubectl top nodes
kubectl top pods -n rl-auto

# Check HPA conditions
kubectl describe hpa work-hpa -n rl-auto

# Check resource requests (required for HPA)
kubectl describe deployment work-deploy-hpa -n rl-auto
```

### CPU Metrics Not Available

```bash
# Verify metrics server is running
kubectl get pods -n kube-system | grep metrics-server

# Check if kind has metrics server enabled
kubectl get apiservice v1beta1.metrics.k8s.io
```

### HPA Events

```bash
# View HPA scaling events
kubectl get events -n rl-auto --field-selector involvedObject.name=work-hpa

# View all scaling events
kubectl get events -n rl-auto | grep -i scale
```

This setup provides a comprehensive comparison between RL-based, threshold-based, and CPU-based autoscaling approaches, allowing you to evaluate the strengths and weaknesses of each method under the same load conditions.
