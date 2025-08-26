# Running the RL Controller

This guide shows how to deploy and monitor the RL (Q-learning) autoscaler controller.

## Prerequisites

Ensure you have completed the basic setup:

```bash
# 1. Create kind cluster
kind create cluster --name rl --config kind.yaml

# 2. Build and deploy base components
./scripts/dev-build-apply.sh
```

## Quick Start

Deploy RL controller with interactive monitoring:

```bash
./scripts/dev-run-rl.sh
```

This script will:
1. Check prerequisites (namespace, workload deployment)
2. Remove any existing baseline controller
3. Deploy the RL controller
4. Show deployment status
5. Offer interactive monitoring options

## Manual Deployment

### Deploy RL Controller

```bash
# Deploy RL controller
kubectl apply -f k8s/controller-rl.yaml -n rl-auto

# Wait for it to be ready
kubectl wait --for=condition=available deployment/controller-rl -n rl-auto --timeout=60s

# Check status
kubectl get pods -n rl-auto
```

### Monitor RL Learning

```bash
# Watch deployments
kubectl get deploy -n rl-auto -w

# Watch pod scaling in real-time
watch kubectl get pods -l app=work -n rl-auto

# Tail RL controller logs
kubectl logs -f deployment/controller-rl -n rl-auto

# Filter only learning steps
kubectl logs -f deployment/controller-rl -n rl-auto | grep "STEP:"
```

## CSV Data Collection

The RL controller logs detailed step data to a CSV file for analysis.

### CSV Format

The CSV file (`/var/log/rl/steps.csv`) contains these columns:

```csv
ts,p95,p95_next,n,action,n_next,reward,eps
2025-08-25 04:45:00.123,280.5,165.2,2,1,3,1.400,0.195
2025-08-25 04:45:05.456,165.2,170.1,3,0,3,1.800,0.194
```

**Columns:**
- `ts`: Timestamp (YYYY-MM-DD HH:MM:SS.mmm)
- `p95`: P95 latency before action (ms)
- `p95_next`: P95 latency after action (ms)
- `n`: Replica count before action
- `action`: Action taken (-1, 0, 1)
- `n_next`: Replica count after action
- `reward`: Computed reward value
- `eps`: Epsilon (exploration rate)

### Collect CSV Data

```bash
# Collect CSV file to ./artifacts/
./scripts/collect-logs.sh

# Show CSV file status without copying
./scripts/collect-logs.sh info

# Tail CSV file in real-time
./scripts/collect-logs.sh tail

# Show help
./scripts/collect-logs.sh help
```

### Sample Collection Output

```bash
$ ./scripts/collect-logs.sh
[INFO] Collecting RL controller logs...
[INFO] Found RL controller pod: controller-rl-7d8f9b5c4-xyz12
[INFO] Created artifacts directory: ./artifacts
[INFO] Copying CSV file from pod...
[SUCCESS] CSV file copied successfully!
[INFO]   Source: controller-rl-7d8f9b5c4-xyz12:/var/log/rl/steps.csv
[INFO]   Destination: ./artifacts/rl_steps_20250825_044500.csv
[INFO]   Lines: 125 (including header)
[INFO]   Size: 4.2K
[INFO] Created symlink: ./artifacts/rl_steps_latest.csv -> rl_steps_20250825_044500.csv

[INFO] Preview (first 5 lines):
ts,p95,p95_next,n,action,n_next,reward,eps
2025-08-25 04:45:00.123,280.50,165.20,2,1,3,1.400,0.1950
2025-08-25 04:45:05.456,165.20,170.10,3,0,3,1.800,0.1945
```

## Understanding RL Controller Behavior

### Learning Process

The RL controller learns through experience using Q-learning:

1. **Exploration Phase** (high ε): Takes random actions to discover the environment
2. **Learning Phase** (medium ε): Balances exploration with exploitation
3. **Exploitation Phase** (low ε): Primarily uses learned policy

### Log Format

Each learning step is logged in this format:

```
STEP: 2025-08-25 04:45:00 | P95: 180.5->165.2ms | Replicas: 2->3 | Action: 1 | Reward: 1.40 | Eps: 0.195
```

**Fields:**
- **Timestamp**: When the step occurred
- **P95**: Latency before -> after action (milliseconds)
- **Replicas**: Replica count before -> after action
- **Action**: -1 (scale down), 0 (no change), 1 (scale up)
- **Reward**: Computed reward for the action
- **Eps**: Current exploration rate (epsilon)

### Good Behavior Indicators

**🟢 Healthy Learning:**
```
STEP: 2025-08-25 04:45:00 | P95: 280.5->165.2ms | Replicas: 2->3 | Action: 1 | Reward: 1.40 | Eps: 0.195
STEP: 2025-08-25 04:45:05 | P95: 165.2->170.1ms | Replicas: 3->3 | Action: 0 | Reward: 1.80 | Eps: 0.194
STEP: 2025-08-25 04:45:10 | P95: 170.1->160.5ms | Replicas: 3->3 | Action: 0 | Reward: 1.90 | Eps: 0.193
```

- ✅ P95 latency decreasing after scale-up actions
- ✅ Positive rewards for good decisions
- ✅ Epsilon gradually decreasing (0.2 → 0.05)
- ✅ Appropriate actions (scale up when P95 high, no-change when stable)

**🟡 Learning Phase:**
```
STEP: 2025-08-25 04:45:00 | P95: 180.5->190.2ms | Replicas: 3->2 | Action: -1 | Reward: -4.20 | Eps: 0.180
STEP: 2025-08-25 04:45:05 | P95: 190.2->280.5ms | Replicas: 2->3 | Action: 1 | Reward: -2.10 | Eps: 0.179
```

- ⚠️ Some negative rewards as agent learns
- ⚠️ Occasional suboptimal actions (exploration)
- ✅ Agent correcting mistakes in subsequent steps

**🔴 Problematic Behavior:**
```
STEP: 2025-08-25 04:45:00 | P95: -1.0->-1.0ms | Replicas: -1->-1 | Action: 0 | Reward: 0.00 | Eps: 0.200
```

- ❌ P95 = -1 indicates probe failures
- ❌ Replicas = -1 indicates Kubernetes API issues
- ❌ Check network connectivity and RBAC permissions

### Load Generator Phases

The RL controller will adapt to these load patterns:

**Phase 1 (Low Load)**: 5 RPS, n=1000
- Expected: Low P95 (~50-100ms), minimal scaling

**Phase 2 (High Load)**: 40 RPS, n=2000  
- Expected: High P95 initially, scale-up actions, P95 reduction

**Phase 3 (Low Load)**: 5 RPS, n=800
- Expected: Low P95, potential scale-down actions

**Phase 4 (Very High Load)**: 60 RPS, n=2500
- Expected: Very high P95, aggressive scale-up, emergency scaling possible

### Emergency Scaling

If P95 > 1000ms for 2 consecutive measurements:

```
[WARN] High P95 detected: 1250.5ms (count: 1)
[WARN] High P95 detected: 1180.2ms (count: 2)
[WARN] EMERGENCY SCALING: 3 -> 4 replicas due to P95=1180.2ms
```

- 🚨 Automatic scale to max(current_replicas, 4)
- 🚨 Cooldown set to 2 steps
- 🚨 Indicates severe overload condition

## Data Analysis

### Using CSV Data

The collected CSV data can be analyzed with various tools:

```bash
# View latest CSV file
cat ./artifacts/rl_steps_latest.csv

# Count total steps
wc -l ./artifacts/rl_steps_latest.csv

# Filter by action type
grep ",1," ./artifacts/rl_steps_latest.csv  # Scale up actions
grep ",0," ./artifacts/rl_steps_latest.csv  # No change actions
grep ",-1," ./artifacts/rl_steps_latest.csv # Scale down actions

# Calculate average reward
awk -F',' 'NR>1 {sum+=$7; count++} END {print "Average reward:", sum/count}' ./artifacts/rl_steps_latest.csv

# Show epsilon decay over time
awk -F',' 'NR>1 {print $1, $8}' ./artifacts/rl_steps_latest.csv | tail -20
```

### Python Analysis Example

```python
import pandas as pd
import matplotlib.pyplot as plt

# Load CSV data
df = pd.read_csv('./artifacts/rl_steps_latest.csv')
df['ts'] = pd.to_datetime(df['ts'])

# Plot P95 latency over time
plt.figure(figsize=(12, 6))
plt.subplot(2, 2, 1)
plt.plot(df['ts'], df['p95_next'])
plt.title('P95 Latency Over Time')
plt.ylabel('P95 (ms)')

# Plot replica count over time
plt.subplot(2, 2, 2)
plt.plot(df['ts'], df['n_next'])
plt.title('Replica Count Over Time')
plt.ylabel('Replicas')

# Plot reward over time
plt.subplot(2, 2, 3)
plt.plot(df['ts'], df['reward'])
plt.title('Reward Over Time')
plt.ylabel('Reward')

# Plot epsilon decay
plt.subplot(2, 2, 4)
plt.plot(df['ts'], df['eps'])
plt.title('Epsilon Decay')
plt.ylabel('Epsilon')

plt.tight_layout()
plt.show()
```

## Monitoring Commands

### Real-time Monitoring

```bash
# Watch all deployments
kubectl get deploy -n rl-auto -w

# Watch workload pod scaling
watch kubectl get pods -l app=work -n rl-auto

# Monitor RL controller logs
kubectl logs -f deployment/controller-rl -n rl-auto

# Filter learning steps only
kubectl logs -f deployment/controller-rl -n rl-auto | grep "STEP:"

# Monitor load generator phases
kubectl logs -f deployment/loadgen -n rl-auto

# Monitor workload service
kubectl logs -f deployment/work-deploy -n rl-auto

# Tail CSV data in real-time
./scripts/collect-logs.sh tail
```

### Status Checks

```bash
# Check all pods
kubectl get pods -n rl-auto

# Check resource usage
kubectl top pods -n rl-auto

# Check deployment status
kubectl get deployments -n rl-auto

# Describe RL controller pod
kubectl describe pod -l app=controller-rl -n rl-auto

# Check CSV file status
./scripts/collect-logs.sh info
```

## Switching Controllers

### Switch to Baseline Controller

```bash
# Remove RL controller
kubectl delete -f k8s/controller-rl.yaml -n rl-auto

# Deploy baseline controller
kubectl apply -f k8s/controller-baseline.yaml -n rl-auto

# Monitor baseline decisions
kubectl logs -f deployment/controller-baseline -n rl-auto | grep "\[BASE\]"
```

### Switch Back to RL Controller

```bash
# Remove baseline controller
kubectl delete -f k8s/controller-baseline.yaml -n rl-auto

# Deploy RL controller
kubectl apply -f k8s/controller-rl.yaml -n rl-auto

# Monitor RL learning
kubectl logs -f deployment/controller-rl -n rl-auto | grep "STEP:"
```

## Performance Analysis

### Key Metrics to Track

1. **P95 Latency Trends**: Should stabilize around target (200ms)
2. **Scaling Frequency**: Should decrease as agent learns
3. **Reward Trends**: Should increase over time
4. **Epsilon Decay**: Should decrease from 0.2 to 0.05
5. **Action Distribution**: Should favor appropriate actions

### Expected Learning Timeline

- **Minutes 0-5**: High exploration, frequent scaling, mixed rewards
- **Minutes 5-15**: Learning optimal policies, improving rewards
- **Minutes 15+**: Stable performance, minimal unnecessary scaling

### Comparison with Baseline

Run both controllers sequentially to compare:

- **Latency Performance**: Which maintains P95 closer to target?
- **Resource Efficiency**: Which uses fewer replicas on average?
- **Adaptation Speed**: Which responds faster to load changes?
- **Stability**: Which has fewer unnecessary scaling actions?

## Troubleshooting

### RL Controller Not Starting

```bash
# Check pod status
kubectl describe pod -l app=controller-rl -n rl-auto

# Check logs for errors
kubectl logs deployment/controller-rl -n rl-auto

# Common issues:
# - RBAC permissions
# - Image pull failures
# - Configuration errors
# - Volume mount issues
```

### CSV Logging Issues

```bash
# Check if volume is mounted
kubectl describe pod -l app=controller-rl -n rl-auto | grep -A5 "Mounts:"

# Check CSV file status
./scripts/collect-logs.sh info

# Check directory permissions
kubectl exec -n rl-auto deployment/controller-rl -- ls -la /var/log/rl/
```

### Probe Failures (P95 = -1)

```bash
# Check service connectivity
kubectl run test-pod --rm -i --tty --image=curlimages/curl -n rl-auto -- sh
# Inside pod: curl work-svc/health

# Check service status
kubectl get svc work-svc -n rl-auto
kubectl get endpoints work-svc -n rl-auto
```

### No Scaling Actions

```bash
# Check RBAC permissions
kubectl auth can-i get deployments --as=system:serviceaccount:rl-auto:rl-controller-sa -n rl-auto
kubectl auth can-i patch deployments/scale --as=system:serviceaccount:rl-auto:rl-controller-sa -n rl-auto

# Check deployment exists
kubectl get deployment work-deploy -n rl-auto
```

### High Error Rates

```bash
# Check workload pod health
kubectl get pods -l app=work -n rl-auto
kubectl logs -f deployment/work-deploy -n rl-auto

# Check resource limits
kubectl describe pod -l app=work -n rl-auto
```

## Advanced Usage

### Custom Configuration

Modify environment variables in `k8s/controller-rl.yaml`:

```yaml
env:
- name: LEARNING_RATE
  value: "0.1"  # Slower learning
- name: INITIAL_EPSILON  
  value: "0.5"  # More exploration
- name: TARGET_P95
  value: "150"  # Stricter latency target
```

### Extended Monitoring

```bash
# Export logs for analysis
kubectl logs deployment/controller-rl -n rl-auto > rl-controller.log

# Extract learning steps
grep "STEP:" rl-controller.log > learning-steps.log

# Monitor Q-table growth
kubectl logs deployment/controller-rl -n rl-auto | grep "qTable size"

# Collect CSV data periodically
./scripts/collect-logs.sh
```

This documentation provides everything needed to successfully deploy, monitor, and analyze the RL controller's learning behavior with comprehensive CSV data collection!
