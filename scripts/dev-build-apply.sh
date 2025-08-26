#!/bin/bash

# Development build and apply script for RL Autoscaler
# Builds all components and deploys to kind cluster

set -e  # Exit on any error

# Colors for output
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
NC='\033[0m' # No Color

# Configuration
CLUSTER_NAME="rl"
NAMESPACE="rl-auto"
VERSION="0.1.0"

# Function to print colored output
log_info() {
    echo -e "${BLUE}[INFO]${NC} $1"
}

log_success() {
    echo -e "${GREEN}[SUCCESS]${NC} $1"
}

log_warning() {
    echo -e "${YELLOW}[WARNING]${NC} $1"
}

log_error() {
    echo -e "${RED}[ERROR]${NC} $1"
}

# Function to check if kind cluster exists
check_cluster() {
    if ! kind get clusters | grep -q "^${CLUSTER_NAME}$"; then
        log_error "Kind cluster '${CLUSTER_NAME}' not found!"
        log_info "Create it with: kind create cluster --name ${CLUSTER_NAME} --config kind.yaml"
        exit 1
    fi
    log_success "Kind cluster '${CLUSTER_NAME}' found"
}

# Function to build JAR files
build_jars() {
    log_info "Building JAR files..."
    
    log_info "  Building service JAR..."
    ./gradlew :service:bootJar
    
    log_info "  Building loadgen JAR..."
    ./gradlew :loadgen:jar
    
    log_info "  Building controller-rl JAR..."
    ./gradlew :controller-rl:jar
    
    log_info "  Building controller-baseline JAR..."
    ./gradlew :controller-baseline:jar
    
    log_success "All JAR files built successfully"
}

# Function to build Docker images
build_images() {
    log_info "Building Docker images..."
    
    # Service image
    log_info "  Building rl/service:${VERSION}..."
    cd service
    docker build -t rl/service:${VERSION} .
    cd ..
    
    # Loadgen image
    log_info "  Building rl/loadgen:${VERSION}..."
    cd loadgen
    docker build -t rl/loadgen:${VERSION} .
    cd ..
    
    # Controller-RL image
    log_info "  Building rl/controller-rl:${VERSION}..."
    cd controller-rl
    docker build -t rl/controller-rl:${VERSION} .
    cd ..
    
    # Controller-Baseline image
    log_info "  Building rl/controller-baseline:${VERSION}..."
    cd controller-baseline
    docker build -t rl/controller-baseline:${VERSION} .
    cd ..
    
    log_success "All Docker images built successfully"
}

# Function to load images into kind cluster
load_images() {
    log_info "Loading Docker images into kind cluster '${CLUSTER_NAME}'..."
    
    kind load docker-image rl/service:${VERSION} --name ${CLUSTER_NAME}
    log_info "  Loaded rl/service:${VERSION}"
    
    kind load docker-image rl/loadgen:${VERSION} --name ${CLUSTER_NAME}
    log_info "  Loaded rl/loadgen:${VERSION}"
    
    kind load docker-image rl/controller-rl:${VERSION} --name ${CLUSTER_NAME}
    log_info "  Loaded rl/controller-rl:${VERSION}"
    
    kind load docker-image rl/controller-baseline:${VERSION} --name ${CLUSTER_NAME}
    log_info "  Loaded rl/controller-baseline:${VERSION}"
    
    log_success "All images loaded into kind cluster"
}

# Function to apply Kubernetes manifests
apply_manifests() {
    log_info "Applying Kubernetes manifests..."
    
    # Create namespace if it doesn't exist
    kubectl create namespace ${NAMESPACE} --dry-run=client -o yaml | kubectl apply -f -
    log_info "  Namespace '${NAMESPACE}' ready"
    
    # Apply RBAC
    log_info "  Applying RBAC..."
    kubectl apply -n ${NAMESPACE} -f k8s/rbac.yaml
    
    # Apply workload
    log_info "  Applying workload..."
    kubectl apply -n ${NAMESPACE} -f k8s/workload.yaml
    
    # Apply loadgen
    log_info "  Applying loadgen..."
    kubectl apply -n ${NAMESPACE} -f k8s/loadgen.yaml
    
    log_success "All manifests applied successfully"
}

# Function to show deployment status
show_status() {
    log_info "Checking deployment status..."
    
    echo ""
    log_info "Deployments:"
    kubectl get deployments -n ${NAMESPACE}
    
    echo ""
    log_info "Services:"
    kubectl get services -n ${NAMESPACE}
    
    echo ""
    log_info "Pods:"
    kubectl get pods -n ${NAMESPACE}
    
    echo ""
    log_info "Waiting for workload to be ready..."
    kubectl wait --for=condition=ready pod -l app=work -n ${NAMESPACE} --timeout=60s || log_warning "Workload pod not ready within 60s"
    
    echo ""
    log_success "Deployment complete!"
    echo ""
    log_info "Next steps:"
    echo "  - Deploy RL controller:       kubectl apply -n ${NAMESPACE} -f k8s/controller-rl.yaml"
    echo "  - Deploy baseline controller: kubectl apply -n ${NAMESPACE} -f k8s/controller-baseline.yaml"
    echo "  - Monitor loadgen:            kubectl logs -f -l app=loadgen -n ${NAMESPACE}"
    echo "  - Monitor workload:           kubectl logs -f -l app=work -n ${NAMESPACE}"
    echo "  - Watch scaling:              watch kubectl get pods -l app=work -n ${NAMESPACE}"
}

# Main execution
main() {
    log_info "Starting RL Autoscaler development build and deploy..."
    echo ""
    
    # Check prerequisites
    check_cluster
    
    # Build phase
    build_jars
    build_images
    
    # Deploy phase
    load_images
    apply_manifests
    
    # Status check
    show_status
}

# Handle script arguments
case "${1:-}" in
    "jars")
        log_info "Building JAR files only..."
        build_jars
        ;;
    "images")
        log_info "Building Docker images only..."
        build_images
        ;;
    "load")
        log_info "Loading images into kind cluster only..."
        load_images
        ;;
    "apply")
        log_info "Applying Kubernetes manifests only..."
        apply_manifests
        ;;
    "status")
        log_info "Showing deployment status..."
        show_status
        ;;
    "help"|"-h"|"--help")
        echo "Usage: $0 [command]"
        echo ""
        echo "Commands:"
        echo "  (no args)  - Full build and deploy pipeline"
        echo "  jars       - Build JAR files only"
        echo "  images     - Build Docker images only"
        echo "  load       - Load images into kind cluster only"
        echo "  apply      - Apply Kubernetes manifests only"
        echo "  status     - Show deployment status"
        echo "  help       - Show this help message"
        echo ""
        echo "Environment variables:"
        echo "  CLUSTER_NAME - Kind cluster name (default: rl)"
        echo "  NAMESPACE    - Kubernetes namespace (default: rl-auto)"
        echo "  VERSION      - Image version tag (default: 0.1.0)"
        ;;
    "")
        # No arguments - run full pipeline
        main
        ;;
    *)
        log_error "Unknown command: $1"
        log_info "Use '$0 help' for usage information"
        exit 1
        ;;
esac
