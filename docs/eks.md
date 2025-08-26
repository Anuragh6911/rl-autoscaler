# Running RL Autoscaler on Amazon EKS

This guide shows how to deploy the RL autoscaler experiment on Amazon EKS instead of local kind cluster.

## Prerequisites

- **AWS CLI** - Configured with appropriate credentials
- **eksctl** - EKS cluster management tool
- **kubectl** - Kubernetes command-line tool
- **Docker** - For building container images
- **Java 17+** and **Gradle** - For building applications

## EKS Cluster Configuration

### 1. Create EKS Cluster Config

Create `eks-cluster.yaml`:

```yaml
apiVersion: eksctl.io/v1alpha5
kind: ClusterConfig

metadata:
  name: rl-autoscaler
  region: us-west-2
  version: "1.28"

# IAM settings
iam:
  withOIDC: true

# Managed node groups
managedNodeGroups:
  - name: rl-nodes
    instanceType: t3.medium
    desiredCapacity: 2
    minSize: 1
    maxSize: 4
    volumeSize: 20
    ssh:
      allow: false
    iam:
      withAddonPolicies:
        imageBuilder: true
        autoScaler: true
        cloudWatch: true
        ebs: true
    tags:
      Environment: dev
      Project: rl-autoscaler

# Add-ons
addons:
  - name: vpc-cni
  - name: coredns
  - name: kube-proxy
  - name: aws-ebs-csi-driver

# CloudWatch logging
cloudWatch:
  clusterLogging:
    enable: ["api", "audit", "authenticator", "controllerManager", "scheduler"]
```

### 2. Create EKS Cluster

```bash
# Create the cluster (takes 15-20 minutes)
eksctl create cluster -f eks-cluster.yaml

# Verify cluster is ready
kubectl get nodes
kubectl get pods -A
```

## IAM Permissions

### Required IAM Policies for Your User

Your AWS user/role needs these permissions:

```json
{
    "Version": "2012-10-17",
    "Statement": [
        {
            "Effect": "Allow",
            "Action": [
                "eks:*",
                "ec2:DescribeInstances",
                "ec2:DescribeRouteTables",
                "ec2:DescribeSecurityGroups",
                "ec2:DescribeSubnets",
                "ec2:DescribeVpcs",
                "iam:CreateRole",
                "iam:DeleteRole",
                "iam:AttachRolePolicy",
                "iam:DetachRolePolicy",
                "iam:CreateInstanceProfile",
                "iam:DeleteInstanceProfile",
                "iam:AddRoleToInstanceProfile",
                "iam:RemoveRoleFromInstanceProfile",
                "iam:PassRole",
                "iam:GetRole",
                "iam:ListAttachedRolePolicies",
                "cloudformation:*",
                "ecr:*"
            ],
            "Resource": "*"
        }
    ]
}
```

### Attach Managed Policies

Alternatively, attach these AWS managed policies to your user:

- `AmazonEKSClusterPolicy`
- `AmazonEKSWorkerNodePolicy`
- `AmazonEKS_CNI_Policy`
- `AmazonEC2ContainerRegistryFullAccess`
- `CloudFormationFullAccess`

## ECR Setup

### 1. Create ECR Repositories

```bash
# Set your AWS account ID and region
export AWS_ACCOUNT_ID=$(aws sts get-caller-identity --query Account --output text)
export AWS_REGION=us-west-2

# Create ECR repositories
aws ecr create-repository --repository-name rl-autoscaler/service --region $AWS_REGION
aws ecr create-repository --repository-name rl-autoscaler/loadgen --region $AWS_REGION
aws ecr create-repository --repository-name rl-autoscaler/controller-rl --region $AWS_REGION
aws ecr create-repository --repository-name rl-autoscaler/controller-baseline --region $AWS_REGION

# Get ECR login token
aws ecr get-login-password --region $AWS_REGION | docker login --username AWS --password-stdin $AWS_ACCOUNT_ID.dkr.ecr.$AWS_REGION.amazonaws.com
```

### 2. Build and Push Images

```bash
# Build all JARs first
./gradlew :service:bootJar
./gradlew :loadgen:jar
./gradlew :controller-rl:jar
./gradlew :controller-baseline:jar

# Build and push service image
cd service
docker build -t $AWS_ACCOUNT_ID.dkr.ecr.$AWS_REGION.amazonaws.com/rl-autoscaler/service:latest .
docker push $AWS_ACCOUNT_ID.dkr.ecr.$AWS_REGION.amazonaws.com/rl-autoscaler/service:latest
cd ..

# Build and push loadgen image
cd loadgen
docker build -t $AWS_ACCOUNT_ID.dkr.ecr.$AWS_REGION.amazonaws.com/rl-autoscaler/loadgen:latest .
docker push $AWS_ACCOUNT_ID.dkr.ecr.$AWS_REGION.amazonaws.com/rl-autoscaler/loadgen:latest
cd ..

# Build and push controller-rl image
cd controller-rl
docker build -t $AWS_ACCOUNT_ID.dkr.ecr.$AWS_REGION.amazonaws.com/rl-autoscaler/controller-rl:latest .
docker push $AWS_ACCOUNT_ID.dkr.ecr.$AWS_REGION.amazonaws.com/rl-autoscaler/controller-rl:latest
cd ..

# Build and push controller-baseline image
cd controller-baseline
docker build -t $AWS_ACCOUNT_ID.dkr.ecr.$AWS_REGION.amazonaws.com/rl-autoscaler/controller-baseline:latest .
docker push $AWS_ACCOUNT_ID.dkr.ecr.$AWS_REGION.amazonaws.com/rl-autoscaler/controller-baseline:latest
cd ..
```

## Updated Kubernetes Manifests

### 1. Workload Manifest (`k8s/workload-eks.yaml`)

```yaml
apiVersion: v1
kind: Namespace
metadata:
  name: rl-auto
---
apiVersion: apps/v1
kind: Deployment
metadata:
  name: work-deploy
  namespace: rl-auto
  labels:
    app: work
spec:
  replicas: 1
  selector:
    matchLabels:
      app: work
  template:
    metadata:
      labels:
        app: work
    spec:
      containers:
      - name: work
        image: <AWS_ACCOUNT_ID>.dkr.ecr.<AWS_REGION>.amazonaws.com/rl-autoscaler/service:latest
        imagePullPolicy: Always
        ports:
        - containerPort: 8080
          name: http
        livenessProbe:
          httpGet:
            path: /health
            port: 8080
          initialDelaySeconds: 30
          periodSeconds: 10
          timeoutSeconds: 5
          failureThreshold: 3
        readinessProbe:
          httpGet:
            path: /health
            port: 8080
          initialDelaySeconds: 5
          periodSeconds: 5
          timeoutSeconds: 3
          failureThreshold: 3
        resources:
          requests:
            memory: "256Mi"
            cpu: "100m"
          limits:
            memory: "512Mi"
            cpu: "500m"
---
apiVersion: v1
kind: Service
metadata:
  name: work-svc
  namespace: rl-auto
  labels:
    app: work
spec:
  type: ClusterIP
  ports:
  - port: 80
    targetPort: 8080
    protocol: TCP
    name: http
  selector:
    app: work
```

### 2. Load Generator Manifest (`k8s/loadgen-eks.yaml`)

```yaml
apiVersion: apps/v1
kind: Deployment
metadata:
  name: loadgen
  namespace: rl-auto
  labels:
    app: loadgen
spec:
  replicas: 1
  selector:
    matchLabels:
      app: loadgen
  template:
    metadata:
      labels:
        app: loadgen
    spec:
      containers:
      - name: loadgen
        image: <AWS_ACCOUNT_ID>.dkr.ecr.<AWS_REGION>.amazonaws.com/rl-autoscaler/loadgen:latest
        imagePullPolicy: Always
        env:
        - name: TARGET_URL
          value: "http://work-svc.rl-auto.svc.cluster.local/work"
        - name: JAVA_OPTS
          value: "-Xmx256m -Xms128m"
        resources:
          requests:
            memory: "128Mi"
            cpu: "50m"
          limits:
            memory: "256Mi"
            cpu: "200m"
```

### 3. RL Controller Manifest (`k8s/controller-rl-eks.yaml`)

```yaml
apiVersion: apps/v1
kind: Deployment
metadata:
  name: controller-rl
  namespace: rl-auto
  labels:
    app: controller-rl
spec:
  replicas: 1
  selector:
    matchLabels:
      app: controller-rl
  template:
    metadata:
      labels:
        app: controller-rl
    spec:
      serviceAccountName: rl-controller-sa
      containers:
      - name: controller-rl
        image: <AWS_ACCOUNT_ID>.dkr.ecr.<AWS_REGION>.amazonaws.com/rl-autoscaler/controller-rl:latest
        imagePullPolicy: Always
        env:
        - name: TARGET_P95
          value: "200"
        - name: MIN_REPLICAS
          value: "1"
        - name: MAX_REPLICAS
          value: "6"
        - name: INTERVAL_SEC
          value: "5"
        - name: NAMESPACE
          value: "rl-auto"
        - name: DEPLOYMENT
          value: "work-deploy"
        - name: PROBE_URL
          value: "http://work-svc.rl-auto.svc.cluster.local/work?n=1500"
        - name: LEARNING_RATE
          value: "0.3"
        - name: DISCOUNT_FACTOR
          value: "0.8"
        - name: INITIAL_EPSILON
          value: "0.2"
        - name: EPSILON_DECAY
          value: "0.999"
        - name: MIN_EPSILON
          value: "0.05"
        - name: PROBE_REQUESTS
          value: "150"
        - name: PROBE_TIMEOUT_MS
          value: "2000"
        - name: JAVA_OPTS
          value: "-Xmx512m -Xms256m"
        resources:
          requests:
            memory: "256Mi"
            cpu: "100m"
          limits:
            memory: "512Mi"
            cpu: "300m"
        volumeMounts:
        - name: rl-logs
          mountPath: /var/log/rl
      volumes:
      - name: rl-logs
        emptyDir: {}
```

### 4. Baseline Controller Manifest (`k8s/controller-baseline-eks.yaml`)

```yaml
apiVersion: apps/v1
kind: Deployment
metadata:
  name: controller-baseline
  namespace: rl-auto
  labels:
    app: controller-baseline
spec:
  replicas: 1
  selector:
    matchLabels:
      app: controller-baseline
  template:
    metadata:
      labels:
        app: controller-baseline
    spec:
      serviceAccountName: rl-controller-sa
      containers:
      - name: controller-baseline
        image: <AWS_ACCOUNT_ID>.dkr.ecr.<AWS_REGION>.amazonaws.com/rl-autoscaler/controller-baseline:latest
        imagePullPolicy: Always
        env:
        - name: MIN_REPLICAS
          value: "1"
        - name: MAX_REPLICAS
          value: "6"
        - name: INTERVAL_SEC
          value: "5"
        - name: NAMESPACE
          value: "rl-auto"
        - name: DEPLOYMENT
          value: "work-deploy"
        - name: PROBE_URL
          value: "http://work-svc.rl-auto.svc.cluster.local/work?n=1500"
        - name: PROBE_REQUESTS
          value: "150"
        - name: PROBE_TIMEOUT_MS
          value: "2000"
        - name: SCALE_UP_THRESHOLD
          value: "250"
        - name: SCALE_DOWN_THRESHOLD
          value: "120"
        - name: JAVA_OPTS
          value: "-Xmx256m -Xms128m"
        resources:
          requests:
            memory: "128Mi"
            cpu: "50m"
          limits:
            memory: "256Mi"
            cpu: "200m"
```

### 5. HPA Comparison Manifest (`k8s/hpa-comparison-eks.yaml`)

```yaml
apiVersion: apps/v1
kind: Deployment
metadata:
  name: work-deploy-hpa
  namespace: rl-auto
  labels:
    app: work-hpa
spec:
  replicas: 1
  selector:
    matchLabels:
      app: work-hpa
  template:
    metadata:
      labels:
        app: work-hpa
    spec:
      containers:
      - name: work
        image: <AWS_ACCOUNT_ID>.dkr.ecr.<AWS_REGION>.amazonaws.com/rl-autoscaler/service:latest
        imagePullPolicy: Always
        ports:
        - containerPort: 8080
          name: http
        livenessProbe:
          httpGet:
            path: /health
            port: 8080
          initialDelaySeconds: 30
          periodSeconds: 10
          timeoutSeconds: 5
          failureThreshold: 3
        readinessProbe:
          httpGet:
            path: /health
            port: 8080
          initialDelaySeconds: 5
          periodSeconds: 5
          timeoutSeconds: 3
          failureThreshold: 3
        resources:
          requests:
            memory: "256Mi"
            cpu: "100m"
          limits:
            memory: "512Mi"
            cpu: "500m"
---
apiVersion: v1
kind: Service
metadata:
  name: work-svc-hpa
  namespace: rl-auto
  labels:
    app: work-hpa
spec:
  type: ClusterIP
  ports:
  - port: 80
    targetPort: 8080
    protocol: TCP
    name: http
  selector:
    app: work-hpa
---
apiVersion: autoscaling/v2
kind: HorizontalPodAutoscaler
metadata:
  name: work-hpa
  namespace: rl-auto
  labels:
    app: work-hpa
spec:
  scaleTargetRef:
    apiVersion: apps/v1
    kind: Deployment
    name: work-deploy-hpa
  minReplicas: 1
  maxReplicas: 6
  metrics:
  - type: Resource
    resource:
      name: cpu
      target:
        type: Utilization
        averageUtilization: 70
  behavior:
    scaleUp:
      stabilizationWindowSeconds: 30
      policies:
      - type: Percent
        value: 100
        periodSeconds: 15
      - type: Pods
        value: 2
        periodSeconds: 60
      selectPolicy: Max
    scaleDown:
      stabilizationWindowSeconds: 60
      policies:
      - type: Percent
        value: 50
        periodSeconds: 60
      selectPolicy: Min
---
apiVersion: apps/v1
kind: Deployment
metadata:
  name: loadgen-hpa
  namespace: rl-auto
  labels:
    app: loadgen-hpa
spec:
  replicas: 1
  selector:
    matchLabels:
      app: loadgen-hpa
  template:
    metadata:
      labels:
        app: loadgen-hpa
    spec:
      containers:
      - name: loadgen
        image: <AWS_ACCOUNT_ID>.dkr.ecr.<AWS_REGION>.amazonaws.com/rl-autoscaler/loadgen:latest
        imagePullPolicy: Always
        env:
        - name: TARGET_URL
          value: "http://work-svc-hpa.rl-auto.svc.cluster.local/work"
        - name: JAVA_OPTS
          value: "-Xmx256m -Xms128m"
        resources:
          requests:
            memory: "128Mi"
            cpu: "50m"
          limits:
            memory: "256Mi"
            cpu: "200m"
```

## EKS Deployment Script

Create `scripts/eks-deploy.sh`:

```bash
#!/bin/bash

# EKS deployment script for RL Autoscaler
set -e

# Configuration
export AWS_ACCOUNT_ID=$(aws sts get-caller-identity --query Account --output text)
export AWS_REGION=${AWS_REGION:-us-west-2}

echo "Deploying to EKS with Account: $AWS_ACCOUNT_ID, Region: $AWS_REGION"

# Function to substitute placeholders in manifests
substitute_manifests() {
    local manifest_file=$1
    local output_file=$2
    
    sed -e "s/<AWS_ACCOUNT_ID>/$AWS_ACCOUNT_ID/g" \
        -e "s/<AWS_REGION>/$AWS_REGION/g" \
        "$manifest_file" > "$output_file"
}

# Build and push images
echo "Building and pushing images..."
./gradlew :service:bootJar :loadgen:jar :controller-rl:jar :controller-baseline:jar

# Login to ECR
aws ecr get-login-password --region $AWS_REGION | docker login --username AWS --password-stdin $AWS_ACCOUNT_ID.dkr.ecr.$AWS_REGION.amazonaws.com

# Build and push each image
for component in service loadgen controller-rl controller-baseline; do
    echo "Building and pushing $component..."
    cd $component
    docker build -t $AWS_ACCOUNT_ID.dkr.ecr.$AWS_REGION.amazonaws.com/rl-autoscaler/$component:latest .
    docker push $AWS_ACCOUNT_ID.dkr.ecr.$AWS_REGION.amazonaws.com/rl-autoscaler/$component:latest
    cd ..
done

# Apply manifests
echo "Applying Kubernetes manifests..."

# Apply RBAC (no changes needed)
kubectl apply -f k8s/rbac.yaml

# Apply workload with substituted image names
substitute_manifests "k8s/workload-eks.yaml" "/tmp/workload-eks.yaml"
kubectl apply -f /tmp/workload-eks.yaml

# Apply loadgen
substitute_manifests "k8s/loadgen-eks.yaml" "/tmp/loadgen-eks.yaml"
kubectl apply -f /tmp/loadgen-eks.yaml

echo "Base deployment complete!"
echo ""
echo "Deploy controllers:"
echo "  RL Controller:       ./scripts/eks-deploy-rl.sh"
echo "  Baseline Controller: ./scripts/eks-deploy-baseline.sh"
echo "  HPA Comparison:      ./scripts/eks-deploy-hpa.sh"
```

## Individual Controller Deployment Scripts

### RL Controller (`scripts/eks-deploy-rl.sh`)

```bash
#!/bin/bash
set -e

export AWS_ACCOUNT_ID=$(aws sts get-caller-identity --query Account --output text)
export AWS_REGION=${AWS_REGION:-us-west-2}

echo "Deploying RL Controller..."

# Remove baseline controller if exists
kubectl delete -f k8s/controller-baseline-eks.yaml 2>/dev/null || true

# Substitute and apply RL controller
sed -e "s/<AWS_ACCOUNT_ID>/$AWS_ACCOUNT_ID/g" \
    -e "s/<AWS_REGION>/$AWS_REGION/g" \
    k8s/controller-rl-eks.yaml | kubectl apply -f -

echo "RL Controller deployed!"
echo "Monitor with: kubectl logs -f deployment/controller-rl -n rl-auto | grep 'STEP:'"
```

### Baseline Controller (`scripts/eks-deploy-baseline.sh`)

```bash
#!/bin/bash
set -e

export AWS_ACCOUNT_ID=$(aws sts get-caller-identity --query Account --output text)
export AWS_REGION=${AWS_REGION:-us-west-2}

echo "Deploying Baseline Controller..."

# Remove RL controller if exists
kubectl delete -f k8s/controller-rl-eks.yaml 2>/dev/null || true

# Substitute and apply baseline controller
sed -e "s/<AWS_ACCOUNT_ID>/$AWS_ACCOUNT_ID/g" \
    -e "s/<AWS_REGION>/$AWS_REGION/g" \
    k8s/controller-baseline-eks.yaml | kubectl apply -f -

echo "Baseline Controller deployed!"
echo "Monitor with: kubectl logs -f deployment/controller-baseline -n rl-auto | grep '[BASE]'"
```

### HPA Comparison (`scripts/eks-deploy-hpa.sh`)

```bash
#!/bin/bash
set -e

export AWS_ACCOUNT_ID=$(aws sts get-caller-identity --query Account --output text)
export AWS_REGION=${AWS_REGION:-us-west-2}

echo "Deploying HPA Comparison..."

# Substitute and apply HPA comparison
sed -e "s/<AWS_ACCOUNT_ID>/$AWS_ACCOUNT_ID/g" \
    -e "s/<AWS_REGION>/$AWS_REGION/g" \
    k8s/hpa-comparison-eks.yaml | kubectl apply -f -

echo "HPA Comparison deployed!"
echo "Monitor with: watch kubectl get hpa,pods -l app=work-hpa -n rl-auto"
```

## Complete EKS Workflow

### 1. Initial Setup

```bash
# Create EKS cluster
eksctl create cluster -f eks-cluster.yaml

# Create ECR repositories
aws ecr create-repository --repository-name rl-autoscaler/service --region us-west-2
aws ecr create-repository --repository-name rl-autoscaler/loadgen --region us-west-2
aws ecr create-repository --repository-name rl-autoscaler/controller-rl --region us-west-2
aws ecr create-repository --repository-name rl-autoscaler/controller-baseline --region us-west-2
```

### 2. Deploy Base Components

```bash
# Build, push, and deploy base workload
chmod +x scripts/eks-deploy.sh
./scripts/eks-deploy.sh
```

### 3. Deploy Controllers

```bash
# Make scripts executable
chmod +x scripts/eks-deploy-*.sh

# Deploy RL controller
./scripts/eks-deploy-rl.sh

# OR deploy baseline controller
./scripts/eks-deploy-baseline.sh

# OR deploy HPA comparison
./scripts/eks-deploy-hpa.sh
```

### 4. Monitor and Collect Data

```bash
# Monitor RL controller
kubectl logs -f deployment/controller-rl -n rl-auto | grep "STEP:"

# Collect CSV data (modify collect-logs.sh for EKS)
./scripts/collect-logs.sh

# Monitor HPA
watch kubectl get hpa,pods -l app=work-hpa -n rl-auto
```

## Data Collection on EKS

The CSV collection script works the same on EKS:

```bash
# Collect RL controller CSV data
./scripts/collect-logs.sh

# The CSV file is still at /var/log/rl/steps.csv in the pod
# kubectl cp works the same way on EKS
```

## Cost Considerations

### EKS Cluster Costs

- **EKS Control Plane**: ~$0.10/hour ($72/month)
- **t3.medium nodes**: ~$0.0416/hour per node
- **EBS volumes**: ~$0.10/GB/month
- **Data transfer**: Minimal for this experiment

### Estimated Monthly Cost

For a 2-node t3.medium cluster running 24/7:
- Control plane: $72
- 2 × t3.medium: $60
- Storage: $4
- **Total**: ~$136/month

### Cost Optimization

```bash
# Scale down when not in use
eksctl scale nodegroup --cluster=rl-autoscaler --nodes=0 --name=rl-nodes

# Scale up when needed
eksctl scale nodegroup --cluster=rl-autoscaler --nodes=2 --name=rl-nodes

# Delete cluster when done
eksctl delete cluster --name=rl-autoscaler
```

## Cleanup

### Delete Resources

```bash
# Delete applications
kubectl delete namespace rl-auto

# Delete cluster
eksctl delete cluster --name=rl-autoscaler

# Delete ECR repositories
aws ecr delete-repository --repository-name rl-autoscaler/service --force
aws ecr delete-repository --repository-name rl-autoscaler/loadgen --force
aws ecr delete-repository --repository-name rl-autoscaler/controller-rl --force
aws ecr delete-repository --repository-name rl-autoscaler/controller-baseline --force
```

## Troubleshooting

### Image Pull Issues

```bash
# Check ECR repositories exist
aws ecr describe-repositories --region us-west-2

# Verify images are pushed
aws ecr list-images --repository-name rl-autoscaler/service --region us-west-2

# Check pod events
kubectl describe pod -l app=work -n rl-auto
```

### Node Issues

```bash
# Check node status
kubectl get nodes

# Check node capacity
kubectl describe nodes

# Scale nodegroup if needed
eksctl scale nodegroup --cluster=rl-autoscaler --nodes=3 --name=rl-nodes
```

### Networking Issues

```bash
# Check security groups
aws ec2 describe-security-groups --filters "Name=group-name,Values=*rl-autoscaler*"

# Check VPC configuration
eksctl utils describe-stacks --region=us-west-2 --cluster=rl-autoscaler
```

This EKS setup provides a production-like environment for running your RL autoscaler experiments with proper image management, IAM security, and AWS native services.
