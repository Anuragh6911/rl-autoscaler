# RL Autoscaler Java

A Kubernetes-based autoscaling experiment using tabular Q-learning controller written in Java. This project demonstrates how reinforcement learning can be applied to automatically scale workloads based on latency feedback, comparing RL performance against traditional threshold-based autoscaling and Kubernetes HPA.

## Architecture

- **common**: Shared utilities like rolling metrics calculations
- **service**: Spring Boot HTTP workload service with variable latency
- **loadgen**: Bursty HTTP traffic generator with 4-phase load patterns
- **controller-rl**: Tabular Q-learning controller using Fabric8 Kubernetes client
- **controller-baseline**: Simple threshold-based autoscaler for comparison

## Prerequisites

- **Docker** - For building container images
- **kind** (Kubernetes in Docker) - Local Kubernetes cluster
- **kubectl** - Kubernetes command-line tool
- **Java 17+** - Required for building and running
- **Gradle** - Build system (wrapper included)

## 5-Minute Quickstart

### 1. Create kind cluster
```bash
kind create cluster --name rl --config kind.yaml
```

### 2. Build and deploy everything
```bash
./scripts/dev-build-apply.sh
```
This builds all JARs, Docker images, loads them into kind, and deploys the workload and load generator.

### 3. Deploy RL controller
```bash
./scripts/dev-run-rl.sh
```
This deploys the RL controller and offers interactive monitoring options.

### 4. Monitor the experiment
```bash
# Watch replica scaling in real-time
watch kubectl get pods -l app=work -n rl-auto

# Monitor RL learning steps
kubectl logs -f deployment/controller-rl -n rl-auto | grep "STEP:"

# Collect CSV data for analysis
./scripts/collect-logs.sh
```

## Autoscaling Approaches

This project implements and compares three different autoscaling approaches:

### 1. RL Controller (Q-Learning)
```bash
./scripts/dev-run-rl.sh
```
- **Metric**: P95 latency (direct user experience)
- **Algorithm**: Tabular Q-learning with exploration
- **Learning**: Adapts policy through reward feedback
- **Response**: ~10 seconds (active probing)

### 2. Baseline Controller (Threshold-Based)
```bash
./scripts/dev-run-baseline.sh
```
- **Metric**: P95 latency (same as RL)
- **Algorithm**: Fixed threshold rules (250ms up, 120ms down)
- **Learning**: Static policy, no adaptation
- **Response**: ~10 seconds (active probing)

### 3. HPA (CPU-Based)
```bash
./scripts/dev-run-hpa.sh
```
- **Metric**: CPU utilization (resource-based)
- **Algorithm**: Kubernetes native HPA (70% target)
- **Learning**: Static policy with configurable behavior
- **Response**: ~15-60 seconds (metrics collection lag)

See `docs/hpa-comparison.md` for detailed HPA setup and comparison methodology.

## What is Tabular Q-Learning?

**Q-learning** is a reinforcement learning algorithm that learns optimal actions by trial and error. The "Q" represents the quality (expected future reward) of taking a specific action in a given state.

### Our Implementation

**State Space**: 
- **P95 Latency Buckets**: 0 (<150ms), 1 (150-250ms), 2 (>250ms)
- **Current Replicas**: 1-6 replicas

**Actions**:
- `-1`: Scale down (reduce replicas by 1)
- `0`: No change (maintain current replicas)  
- `+1`: Scale up (increase replicas by 1)

**Reward Function**:
```java
reward = 0.0;
if (p95 > 250ms) reward -= 6.0;        // BAD_PENALTY: High latency is bad
else if (p95 < 200ms) reward += 2.0;   // GOOD_BONUS: Low latency is good
reward -= replicas * 0.2;              // COST_PER_REPLICA: Resource cost
if (action != 0) reward -= 0.5;        // CHURN_PENALTY: Prefer stability
```

**Learning Parameters**:
- **Learning Rate (α)**: 0.3 - How quickly to update Q-values
- **Discount Factor (γ)**: 0.8 - How much to value future rewards
- **Epsilon (ε)**: 0.2 → 0.05 - Exploration rate (random actions)

The agent learns by observing: *"When P95 is high and I have few replicas, scaling up usually gives positive reward"*

## Load Generator Phases

The system creates realistic bursty traffic in 4 phases (60 seconds each):

1. **Phase 1**: 5 RPS, n=1000 (Low load, medium work)
2. **Phase 2**: 40 RPS, n=2000 (High load, high work)  
3. **Phase 3**: 5 RPS, n=800 (Low load, low work)
4. **Phase 4**: 60 RPS, n=2500 (Very high load, very high work)

## What to Capture

When running experiments, capture these key metrics:

### Performance Metrics
- **Peak P95 Latency**: Highest observed P95 during load spikes
- **Average P95 Latency**: Mean P95 across entire experiment
- **P95 Stability**: How quickly P95 returns to target after load changes

### Resource Efficiency
- **Average Replicas**: Mean replica count over time
- **Resource Utilization**: Replica-minutes consumed
- **Scaling Frequency**: Total number of scaling actions

### Learning Behavior (RL Controller)
- **Reward Trend**: Should increase over time as agent learns
- **Epsilon Decay**: Should decrease from 0.2 to 0.05
- **Action Distribution**: Ratio of scale-up/down/no-change actions

### Sample Analysis Commands
```bash
# Collect CSV data
./scripts/collect-logs.sh

# Calculate key metrics from CSV
cd artifacts/
awk -F',' 'NR>1 {sum+=$3; count++; if($3>max) max=$3} END {print "Avg P95:", sum/count, "Peak P95:", max}' rl_steps_latest.csv
awk -F',' 'NR>1 {sum+=$6; count++} END {print "Avg Replicas:", sum/count}' rl_steps_latest.csv
awk -F',' 'NR>1 {if($5!=0) actions++} END {print "Total Actions:", actions}' rl_steps_latest.csv
```

## Controller Comparison

### RL Controller (Q-Learning)
- **Algorithm**: Tabular Q-learning with ε-greedy exploration
- **Adaptation**: Learns optimal policies through experience
- **State**: P95 latency buckets × replica count
- **Reward**: Balances latency performance vs resource cost
- **Exploration**: Gradually reduces random actions (ε: 0.2 → 0.05)

### Baseline Controller (Threshold-Based)
- **Algorithm**: Fixed threshold rules
- **Scale Up**: P95 > 250ms AND replicas < MAX
- **Scale Down**: P95 < 120ms AND replicas > MIN
- **Cooldown**: 2 steps after any scaling action
- **No Learning**: Static policy, no adaptation

### HPA (CPU-Based)
- **Algorithm**: Kubernetes native autoscaling
- **Scale Target**: CPU utilization 70%
- **Behavior**: Configurable scale-up/down policies
- **Metrics**: Resource utilization via metrics server
- **Stability**: Built-in stabilization windows

## Development Workflow

### Build and Deploy
```bash
# Full pipeline: build JARs, images, deploy to kind
./scripts/dev-build-apply.sh

# Individual phases
./scripts/dev-build-apply.sh jars     # Build JARs only
./scripts/dev-build-apply.sh images  # Build Docker images only
./scripts/dev-build-apply.sh load    # Load images into kind only
./scripts/dev-build-apply.sh apply   # Apply K8s manifests only
```

### Run Controllers
```bash
# Deploy RL controller
./scripts/dev-run-rl.sh

# Deploy baseline controller  
./scripts/dev-run-baseline.sh

# Deploy HPA comparison
./scripts/dev-run-hpa.sh

# Switch between controllers
kubectl delete -f k8s/controller-rl.yaml -n rl-auto
kubectl apply -f k8s/controller-baseline.yaml -n rl-auto
```

### Monitor and Analyze
```bash
# Real-time monitoring
watch kubectl get pods -l app=work -n rl-auto
kubectl logs -f deployment/controller-rl -n rl-auto | grep "STEP:"
kubectl logs -f deployment/controller-baseline -n rl-auto | grep "\[BASE\]"
watch kubectl get hpa,pods -l app=work-hpa -n rl-auto

# Data collection
./scripts/collect-logs.sh           # Collect CSV data
./scripts/collect-logs.sh info      # Show CSV status
./scripts/collect-logs.sh tail      # Tail CSV in real-time
```

## Configuration

### RL Controller Environment Variables
- `LEARNING_RATE=0.3` - Q-learning learning rate (α)
- `DISCOUNT_FACTOR=0.8` - Q-learning discount factor (γ)  
- `INITIAL_EPSILON=0.2` - Initial exploration rate (ε)
- `TARGET_P95=200` - Target P95 latency (ms)
- `MIN_REPLICAS=1` - Minimum replica count
- `MAX_REPLICAS=6` - Maximum replica count
- `INTERVAL_SEC=5` - Control loop interval

### Baseline Controller Environment Variables
- `SCALE_UP_THRESHOLD=250` - Scale up threshold (ms)
- `SCALE_DOWN_THRESHOLD=120` - Scale down threshold (ms)
- Same replica bounds and interval as RL controller

### HPA Configuration
- `CPU_TARGET=70%` - Target CPU utilization
- `MIN_REPLICAS=1` - Minimum replica count
- `MAX_REPLICAS=6` - Maximum replica count
- Configurable scaling behavior policies

## Comparative Analysis (When runnig for 5 Minutes)

### Performance Comparison

| Metric | RL Controller | Baseline Controller | HPA |
|--------|---------------|-------------------|-----|
| **Primary Metric** | P95 Latency | P95 Latency | CPU Utilization |
| **Avg P95 Latency** | 129.6ms | ~200-400ms* | Unknown** |
| **Peak P95 Latency** | 1,876ms | ~1,000ms* | Unknown** |
| **Avg Replicas** | 1.72 | ~3-4* | 2.0 |
| **Response Time** | ~5-10s | ~5-10s | ~15-60s |
| **Adaptability** | ✅ Learning | ❌ Static | ❌ Static |
| **Resource Efficiency** | ✅ High | ⚠️ Medium | ⚠️ Medium |
