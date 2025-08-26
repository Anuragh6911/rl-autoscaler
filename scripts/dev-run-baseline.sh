#!/bin/bash

# Baseline Controller deployment and monitoring script
# Deploys baseline controller and provides monitoring commands

set -e  # Exit on any error

# Colors for output
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
CYAN='\033[0;36m'
NC='\033[0m' # No Color

# Configuration
NAMESPACE="rl-auto"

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

log_cmd() {
    echo -e "${CYAN}[CMD]${NC} $1"
}

# Function to deploy baseline controller
deploy_baseline_controller() {
    log_info "Deploying baseline controller..."
    
    # Remove RL controller if it exists
    if kubectl get deployment controller-rl -n ${NAMESPACE} >/dev/null 2>&1; then
        log_warning "Removing existing RL controller..."
        kubectl delete -f k8s/controller-rl.yaml -n ${NAMESPACE} || true
        sleep 2
    fi
    
    # Deploy baseline controller
    kubectl apply -f k8s/controller-baseline.yaml -n ${NAMESPACE}
    
    log_success "Baseline controller deployment applied"
    
    # Wait for deployment to be ready
    log_info "Waiting for baseline controller to be ready..."
    kubectl wait --for=condition=available deployment/controller-baseline -n ${NAMESPACE} --timeout=60s
    
    log_success "Baseline controller is ready!"
}

# Function to show monitoring commands
show_monitoring_commands() {
    echo ""
    log_info "Monitoring Commands:"
    echo ""
    
    echo -e "${CYAN}# Tail baseline controller logs:${NC}"
    echo "kubectl logs -f deployment/controller-baseline -n ${NAMESPACE}"
    echo ""
    
    echo -e "${CYAN}# Filter baseline decisions:${NC}"
    echo "kubectl logs -f deployment/controller-baseline -n ${NAMESPACE} | grep '[BASE]'"
    echo ""
    
    echo -e "${YELLOW}# Switch to RL controller:${NC}"
    echo "./scripts/dev-run-rl.sh"
    echo ""
}

# Main execution
main() {
    log_info "Deploying baseline controller..."
    
    deploy_baseline_controller
    show_monitoring_commands
    
    # Start monitoring
    log_info "Starting baseline controller log monitoring..."
    log_cmd "kubectl logs -f deployment/controller-baseline -n ${NAMESPACE} | grep '[BASE]'"
    kubectl logs -f deployment/controller-baseline -n ${NAMESPACE} | grep "\[BASE\]"
}

# Handle script arguments
case "${1:-}" in
    "help"|"-h"|"--help")
        echo "Usage: $0"
        echo ""
        echo "Deploys baseline controller and monitors its decisions."
        echo "Use Ctrl+C to stop monitoring."
        echo ""
        ;;
    *)
        main
        ;;
esac
