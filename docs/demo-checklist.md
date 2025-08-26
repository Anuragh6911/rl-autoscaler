# RL Autoscaler Demo Checklist

Complete this checklist before demonstrating the RL autoscaler to ensure everything works correctly.

## 🧹 Environment Setup

### Clean Environment
- [ ] Delete existing kind cluster: `kind delete cluster --name rl`
- [ ] Create fresh kind cluster: `kind create cluster --name rl --config kind.yaml`
- [ ] Verify cluster is ready: `kubectl cluster-info --context kind-rl`
- [ ] Verify nodes are ready: `kubectl get nodes`

### Build and Deploy
- [ ] Clean build all components: `./gradlew clean build`
- [ ] Build all JARs: `./gradlew :service:bootJar :loadgen:jar :controller-rl:jar :controller-baseline:jar`
- [ ] Build all Docker images: `./scripts/dev-build-apply.sh images`
- [ ] Load images into kind: `./scripts/dev-build-apply.sh load`
- [ ] Apply base manifests: `./scripts/dev-build-apply.sh apply`
- [ ] Verify all pods are running: `kubectl get pods -n rl-auto`

## 🚦 Traffic Generation Validation

### Load Generator Verification
- [ ] Deploy load generator: `kubectl apply -f k8s/loadgen.yaml -n rl-auto`
- [ ] Wait for loadgen pod to be ready: `kubectl wait --for=condition=ready pod -l app=loadgen -n rl-auto --timeout=60s`
- [ ] Check loadgen logs show phase transitions:
  ```bash
  kubectl logs -f deployment/loadgen -n rl-auto
  ```
- [ ] Verify you see output like:
  ```
  Phase 1: Requests=X, Success=Y, Errors=Z, Success Rate=XX.X%
  Switching to phase 2: 40 RPS, n=2000
  ```
- [ ] Confirm workload service is responding: `kubectl logs deployment/work-deploy -n rl-auto | head -10`

### Service Health Check
- [ ] Port forward to service: `kubectl port-forward svc/work-svc 8080:80 -n rl-auto &`
- [ ] Test health endpoint: `curl http://localhost:8080/health` (should return "ok")
- [ ] Test work endpoint: `curl "http://localhost:8080/work?n=1000"` (should return JSON with busy_ms)
- [ ] Stop port forward: `pkill -f "kubectl.*port-forward"`

## 🤖 RL Controller Validation

### Deploy and Basic Function
- [ ] Deploy RL controller: `./scripts/dev-run-rl.sh deploy`
- [ ] Wait for controller to be ready: `kubectl wait --for=condition=available deployment/controller-rl -n rl-auto --timeout=60s`
- [ ] Check controller logs show initialization:
  ```bash
  kubectl logs deployment/controller-rl -n rl-auto | head -20
  ```
- [ ] Verify you see: "RL Controller initialized with α=0.3, γ=0.8, ε=0.2"

### Learning Steps Validation
- [ ] Monitor RL learning steps for 2-3 minutes:
  ```bash
  kubectl logs -f deployment/controller-rl -n rl-auto | grep "STEP:"
  ```
- [ ] Verify STEP logs show proper format:
  ```
  STEP: 2025-08-25 05:15:00 | P95: 180.5->165.2ms | Replicas: 2->3 | Action: 1 | Reward: 1.40 | Eps: 0.195
  ```
- [ ] Confirm P95 values are reasonable (50-500ms range)
- [ ] Confirm replica counts are within bounds (1-6)
- [ ] Confirm actions are valid (-1, 0, 1)
- [ ] Confirm epsilon is decaying (starts ~0.2, decreases over time)

## 🛡️ Safety and Bounds Validation

### Replica Bounds Testing
- [ ] Manually scale to minimum: `kubectl scale deployment work-deploy --replicas=1 -n rl-auto`
- [ ] Wait 30 seconds and verify RL doesn't scale below 1
- [ ] Manually scale to maximum: `kubectl scale deployment work-deploy --replicas=6 -n rl-auto`
- [ ] Wait 30 seconds and verify RL doesn't scale above 6
- [ ] Reset to normal: `kubectl scale deployment work-deploy --replicas=2 -n rl-auto`

### Cooldown Validation
- [ ] Watch for scaling action in logs: `kubectl logs -f deployment/controller-rl -n rl-auto | grep "Scaled from"`
- [ ] After seeing a scaling action, verify next 2 STEP logs show "Action: 0" (cooldown)
- [ ] Confirm logs show: "Cooldown active: X steps remaining"

### Emergency Scaling Test (Optional)
⚠️ **Warning**: This test may cause high latency. Only run if you want to test emergency scaling.
- [ ] Temporarily increase load by scaling loadgen: `kubectl scale deployment loadgen --replicas=3 -n rl-auto`
- [ ] Monitor for P95 > 1000ms in logs
- [ ] If emergency scaling triggers, verify you see: "EMERGENCY SCALING: X -> Y replicas due to P95=XXXXms"
- [ ] Reset loadgen: `kubectl scale deployment loadgen --replicas=1 -n rl-auto`

## 📊 Data Collection and Analysis

### CSV Data Collection
- [ ] Let RL controller run for at least 10 minutes to collect meaningful data
- [ ] Collect CSV data: `./scripts/collect-logs.sh`
- [ ] Verify CSV file exists: `ls -la artifacts/rl_steps_latest.csv`
- [ ] Check CSV has data: `wc -l artifacts/rl_steps_latest.csv` (should be >50 lines)
- [ ] Preview CSV data: `head -5 artifacts/rl_steps_latest.csv`

### Baseline Controller Comparison
- [ ] Switch to baseline controller: `./scripts/dev-run-baseline.sh`
- [ ] Let baseline run for same duration as RL (10+ minutes)
- [ ] Monitor baseline decisions:
  ```bash
  kubectl logs -f deployment/controller-baseline -n rl-auto | grep "\[BASE\]"
  ```
- [ ] Verify baseline logs show format:
  ```
  [BASE] 2025-08-25 05:20:00 | n=3 | p95=280.5ms | action=1 (scale_up)
  ```

### Performance Comparison Table
- [ ] Calculate RL metrics:
  ```bash
  cd artifacts/
  echo "RL Controller Results:"
  awk -F',' 'NR>1 {sum+=$3; count++; if($3>max) max=$3} END {print "Avg P95:", sum/count "ms, Peak P95:", max "ms"}' rl_steps_latest.csv
  awk -F',' 'NR>1 {sum+=$6; count++} END {print "Avg Replicas:", sum/count}' rl_steps_latest.csv
  awk -F',' 'NR>1 {if($5!=0) actions++} END {print "Total Actions:", actions}' rl_steps_latest.csv
  ```
- [ ] Calculate baseline metrics (manual observation or create similar CSV)
- [ ] Create comparison table:

| Metric | Baseline Controller | RL Controller |
|--------|-------------------|---------------|
| Avg P95 Latency | XXX ms | XXX ms |
| Peak P95 Latency | XXX ms | XXX ms |
| Avg Replicas | X.X | X.X |
| Total Scaling Actions | XX | XX |
| Learning Behavior | Static thresholds | Adaptive (ε: 0.2→0.05) |

## 📸 Screenshots and Documentation

### Replica Scaling Visualization
- [ ] Start replica watch in terminal:
  ```bash
  watch kubectl get pods -l app=work -n rl-auto
  ```
- [ ] Take screenshot showing pod scaling in real-time
- [ ] Ensure screenshot shows:
  - Multiple work pods with different ages
  - Pod names with replica numbers
  - Timestamp showing active scaling

### RL Learning Logs
- [ ] Start RL log monitoring:
  ```bash
  kubectl logs -f deployment/controller-rl -n rl-auto | grep "STEP:"
  ```
- [ ] Take screenshot showing:
  - Multiple STEP log entries
  - P95 values changing over time
  - Replica scaling actions (different action values)
  - Epsilon decay progression
  - Reward values (mix of positive/negative during learning)

### Load Generator Activity
- [ ] Take screenshot of load generator logs:
  ```bash
  kubectl logs deployment/loadgen -n rl-auto | tail -20
  ```
- [ ] Ensure screenshot shows phase transitions and request statistics

## 🎯 Demo Readiness Validation

### Final Checks
- [ ] All pods are running: `kubectl get pods -n rl-auto`
- [ ] RL controller is actively learning (recent STEP logs)
- [ ] Load generator is cycling through phases
- [ ] CSV data is being collected
- [ ] Screenshots are clear and informative
- [ ] Comparison table is complete with real data

### Demo Flow Preparation
- [ ] Prepare terminal windows:
  - Window 1: `watch kubectl get pods -l app=work -n rl-auto`
  - Window 2: `kubectl logs -f deployment/controller-rl -n rl-auto | grep "STEP:"`
  - Window 3: `kubectl logs -f deployment/loadgen -n rl-auto`
- [ ] Have comparison table ready to show
- [ ] Have CSV data ready to demonstrate: `./scripts/collect-logs.sh info`

### Backup Plans
- [ ] Know how to quickly restart components if needed:
  ```bash
  kubectl rollout restart deployment/controller-rl -n rl-auto
  kubectl rollout restart deployment/loadgen -n rl-auto
  ```
- [ ] Have baseline controller ready to switch: `./scripts/dev-run-baseline.sh`
- [ ] Know how to show HPA comparison: `./scripts/dev-run-hpa.sh`

## 🚀 Demo Script Outline

### 5-Minute Demo Flow
1. **Show Architecture** (30s)
   - Explain workload, load generator, RL controller
   - Show Q-learning concept: state (P95 buckets + replicas) → action → reward

2. **Show Live Learning** (2 min)
   - Display replica scaling watch
   - Display RL STEP logs
   - Explain what each field means
   - Point out epsilon decay and learning progression

3. **Show Load Patterns** (1 min)
   - Display load generator phases
   - Explain 4-phase bursty pattern
   - Show how RL adapts to different load levels

4. **Show Results** (1 min)
   - Display comparison table
   - Highlight RL advantages (adaptation, user-centric metrics)
   - Show CSV data collection capability

5. **Q&A Buffer** (30s)
   - Be ready to switch to baseline/HPA for comparison
   - Be ready to explain reward function and learning parameters

---

## ✅ Checklist Complete

When all items are checked, your RL autoscaler demo is ready! The system should be:
- ✅ Generating realistic bursty traffic
- ✅ Learning optimal scaling policies through Q-learning
- ✅ Respecting safety bounds and cooldowns
- ✅ Collecting detailed performance data
- ✅ Ready for live demonstration with compelling visuals

**Estimated total setup time**: 30-45 minutes
**Demo duration**: 5-10 minutes
**Audience**: Technical teams interested in ML-driven infrastructure automation
