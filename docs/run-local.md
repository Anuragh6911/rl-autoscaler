# Running RL Autoscaler Locally

This guide shows how to set up and run the RL autoscaler experiment on a local kind cluster.

## Prerequisites

- Docker
- kind
- kubectl
- Java 17+

## Setup Steps

### 1. Create kind cluster

```bash
# Create cluster with custom config
kind create cluster --name rl --config kind.yaml

# Verify cluster is running
kubectl cluster-info --context kind-rl
```

### 2. Build and load service image

```bash
# Build the service jar
./gradlew :service:bootJar

# Build Docker image
cd service
docker build -t rl/service:0.1.0 .
cd ..

# Load image into kind cluster
kind load docker-image rl/service:0.1.0 --name rl
```

### 3. Build and load loadgen image

```bash
# Build the loadgen jar
./gradlew :loadgen:jar

# Build Docker image
cd loadgen
docker build -t rl/loadgen:0.1.0 .
cd ..

# Load image into kind cluster
kind load docker-image rl/loadgen:0.1.0 --name rl
```

### 4. Build and load controller images

```bash
# Build the controller-rl jar
./gradlew :controller-rl:jar

# Build Docker image
cd controller-rl
docker build -t rl/controller-rl:0.1.0 .
cd ..

# Load image into kind cluster
kind load docker-image rl/controller-rl:0.1.0 --name rl

# Build the controller-baseline jar
./gradlew :controller-baseline:jar

# Build Docker image
cd controller-baseline
docker build -t rl/controller-baseline:0.1.0 .
cd ..

# Load image into kind cluster
kind load docker-image rl/controller-baseline:0.1.0 --name rl
```

### 5. Deploy RBAC and workload

```bash
# Apply RBAC for controllers
kubectl apply -f k8s/rbac.yaml

# Apply workload manifests
kubectl apply -f k8s/workload.yaml

# Verify deployment
kubectl -n rl-auto get deploy,svc,pods

# Wait for pod to be ready
kubectl -n rl-auto wait --for=condition=ready pod -l app=work --timeout=60s
```

### 6. Deploy load generator

```bash
# Apply loadgen manifest
kubectl apply -f k8s/loadgen.yaml

# Verify loadgen is running
kubectl -n rl-auto get pods -l app=loadgen

# Watch loadgen logs to see load phases
kubectl -n rl-auto logs -f -l app=loadgen
```

### 7. Deploy controllers (choose one)

#### Option A: RL Controller

```bash
# Apply controller-rl manifest
kubectl apply -f k8s/controller-rl.yaml

# Verify controller is running
kubectl -n rl-auto get pods -l app=controller-rl

# Watch controller logs to see RL learning
kubectl -n rl-auto logs -f -l app=controller-rl
```

#### Option B: Baseline Controller

```bash
# Apply controller-baseline manifest
kubectl apply -f k8s/controller-baseline.yaml

# Verify controller is running
kubectl -n rl-auto get pods -l app=controller-baseline

# Watch controller logs to see threshold-based scaling
kubectl -n rl-auto logs -f -l app=controller-baseline
```

#### Option C: Both Controllers (for comparison)

```bash
# Deploy both controllers
kubectl apply -f k8s/controller-rl.yaml
kubectl apply -f k8s/controller-baseline.yaml

# Note: Both will compete for scaling the same deployment
# Consider running them separately for clean comparison
```

### 8. Test the workload

```bash
# Port forward to test locally
kubectl -n rl-auto port-forward svc/work-svc 8080:80 &

# Test endpoints
curl "http://localhost:8080/health"
curl "http://localhost:8080/work?n=1000"

# Stop port forward
pkill -f "kubectl.*port-forward"
```

## Controller Configurations

### RL Controller

Environment variables:
- `TARGET_P95=200` - Target P95 latency in milliseconds
- `LEARNING_RATE=0.3` - Q-learning learning rate (α)
- `DISCOUNT_FACTOR=0.8` - Q-learning discount factor (γ)
- `INITIAL_EPSILON=0.2` - Initial exploration rate (ε)

### Baseline Controller

Environment variables:
- `SCALE_UP_THRESHOLD=250` - Scale up if P95 > 250ms
- `SCALE_DOWN_THRESHOLD=120` - Scale down if P95 < 120ms

Both controllers share:
- `MIN_REPLICAS=1`, `MAX_REPLICAS=6` - Replica bounds
- `INTERVAL_SEC=5` - Control loop interval
- `PROBE_REQUESTS=150` - Number of probe requests per measurement

## Load Generator Phases

The load generator runs in 4 phases, each lasting 60 seconds:

1. **Phase 1**: 5 RPS, n=1000 (Low load, medium work)
2. **Phase 2**: 40 RPS, n=2000 (High load, high work)  
3. **Phase 3**: 5 RPS, n=800 (Low load, low work)
4. **Phase 4**: 60 RPS, n=2500 (Very high load, very high work)

Then repeats from Phase 1.

## Monitoring

```bash
# Watch pod resource usage
kubectl -n rl-auto top pods

# Watch deployment scaling
watch kubectl -n rl-auto get pods -l app=work

# Monitor RL controller learning
kubectl -n rl-auto logs -f -l app=controller-rl | grep "STEP:"

# Monitor baseline controller decisions
kubectl -n rl-auto logs -f -l app=controller-baseline | grep "\[BASE\]"

# Monitor loadgen phases
kubectl -n rl-auto logs -f -l app=loadgen

# Monitor service logs
kubectl -n rl-auto logs -f -l app=work
```

## Controller Log Formats

### RL Controller
```
STEP: 2025-08-23 18:00:00 | P95: 180.5->165.2ms | Replicas: 2->3 | Action: 1 | Reward: 1.40 | Eps: 0.195
```

### Baseline Controller
```
[BASE] 2025-08-23 18:00:00 | n=3 | p95=280.5ms | action=1 (scale_up)
```

## Emergency Scaling (RL Controller Only)

The RL controller includes emergency scaling logic:
- If P95 > 1000ms for 2 consecutive measurements
- Automatically scales to max(current_replicas, 4)
- Sets cooldown to 2 steps

## Comparison Experiments

To compare RL vs Baseline performance:

1. **Sequential Testing**: Run each controller separately for the same duration
2. **Metric Collection**: Monitor P95 latency, replica count, scaling frequency
3. **Load Phases**: Ensure both controllers experience the same load patterns

```bash
# Run baseline for 30 minutes
kubectl apply -f k8s/controller-baseline.yaml
# ... collect metrics ...
kubectl delete -f k8s/controller-baseline.yaml

# Run RL controller for 30 minutes  
kubectl apply -f k8s/controller-rl.yaml
# ... collect metrics ...
```

## Cleanup

```bash
# Delete the cluster
kind delete cluster --name rl
```

## Troubleshooting

### Check pod logs
```bash
kubectl -n rl-auto logs -l app=work
kubectl -n rl-auto logs -l app=loadgen
kubectl -n rl-auto logs -l app=controller-rl
kubectl -n rl-auto logs -l app=controller-baseline
```

### Check pod status
```bash
kubectl -n rl-auto describe pod -l app=work
kubectl -n rl-auto describe pod -l app=controller-rl
kubectl -n rl-auto describe pod -l app=controller-baseline
```

### Verify images are loaded
```bash
docker exec -it rl-control-plane crictl images | grep rl/
```

### Check RBAC permissions
```bash
kubectl -n rl-auto get serviceaccount,role,rolebinding
kubectl auth can-i get deployments --as=system:serviceaccount:rl-auto:rl-controller-sa -n rl-auto
```

### Scale deployment manually
```bash
kubectl -n rl-auto scale deployment work-deploy --replicas=3
```
