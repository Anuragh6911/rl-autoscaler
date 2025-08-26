#!/bin/bash

# RL Controller deployment and monitoring script
# Deploys RL controller and provides monitoring commands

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

# Function to check prerequisites
check_prerequisites() {
    log_info "Checking prerequisites..."
    
    # Check if namespace exists
    if ! kubectl get namespace ${NAMESPACE} >/dev/null 2>&1; then
        log_error "Namespace '${NAMESPACE}' not found!"
        log_info "Run './scripts/dev-build-apply.sh' first to set up the environment"
        exit 1
    fi
    
    # Check if workload is deployed
    if ! kubectl get deployment work-deploy -n ${NAMESPACE} >/dev/null 2>&1; then
        log_error "Workload deployment 'work-deploy' not found in namespace '${NAMESPACE}'!"
        log_info "Run './scripts/dev-build-apply.sh' first to deploy the workload"
        exit 1
    fi
    
    log_success "Prerequisites check passed"
}

# Function to deploy RL controller
deploy_rl_controller() {
    log_info "Deploying RL controller..."
    
    # Remove baseline controller if it exists
    if kubectl get deployment controller-baseline -n ${NAMESPACE} >/dev/null 2>&1; then
        log_warning "Removing existing baseline controller..."
        kubectl delete -f k8s/controller-baseline.yaml -n ${NAMESPACE} || true
        sleep 2
    fi
    
    # Deploy RL controller
    kubectl apply -f k8s/controller-rl.yaml -n ${NAMESPACE}
    
    log_success "RL controller deployment applied"
    
    # Wait for deployment to be ready
    log_info "Waiting for RL controller to be ready..."
    kubectl wait --for=condition=available deployment/controller-rl -n ${NAMESPACE} --timeout=60s
    
    log_success "RL controller is ready!"
}

# Function to show deployment status
show_status() {
    log_info "Current deployment status:"
    echo ""
    
    log_cmd "kubectl get deployments -n ${NAMESPACE}"
    kubectl get deployments -n ${NAMESPACE}
    echo ""
    
    log_cmd "kubectl get pods -n ${NAMESPACE}"
    kubectl get pods -n ${NAMESPACE}
    echo ""
}

# Function to show monitoring commands
show_monitoring_commands() {
    echo ""
    log_info "Monitoring Commands:"
    echo ""
    
    echo -e "${CYAN}# Watch deployments (Ctrl+C to exit):${NC}"
    echo "kubectl get deploy -n ${NAMESPACE} -w"
    echo ""
    
    echo -e "${CYAN}# Watch pods scaling:${NC}"
    echo "watch kubectl get pods -l app=work -n ${NAMESPACE}"
    echo ""
    
    echo -e "${CYAN}# Tail RL controller logs:${NC}"
    echo "kubectl logs -f deployment/controller-rl -n ${NAMESPACE}"
    echo ""
    
    echo -e "${CYAN}# Filter RL learning steps:${NC}"
    echo "kubectl logs -f deployment/controller-rl -n ${NAMESPACE} | grep 'STEP:'"
    echo ""
    
    echo -e "${CYAN}# Monitor load generator phases:${NC}"
    echo "kubectl logs -f deployment/loadgen -n ${NAMESPACE}"
    echo ""
    
    echo -e "${CYAN}# Monitor workload service:${NC}"
    echo "kubectl logs -f deployment/work-deploy -n ${NAMESPACE}"
    echo ""
    
    echo -e "${YELLOW}# Switch to baseline controller:${NC}"
    echo "./scripts/dev-run-baseline.sh"
    echo ""
    
    echo -e "${YELLOW}# Remove RL controller:${NC}"
    echo "kubectl delete -f k8s/controller-rl.yaml -n ${NAMESPACE}"
    echo ""
}

# Function to start interactive monitoring
start_monitoring() {
    log_info "Starting interactive monitoring..."
    echo ""
    
    echo "Choose monitoring option:"
    echo "1) Watch deployments"
    echo "2) Watch pod scaling"  
    echo "3) Tail RL controller logs"
    echo "4) Filter RL learning steps"
    echo "5) Monitor load generator"
    echo "6) Show all commands and exit"
    echo ""
    
    read -p "Enter choice (1-6): " choice
    echo ""
    
    case $choice in
        1)
            log_cmd "kubectl get deploy -n ${NAMESPACE} -w"
            kubectl get deploy -n ${NAMESPACE} -w
            ;;
        2)
            log_cmd "watch kubectl get pods -l app=work -n ${NAMESPACE}"
            watch kubectl get pods -l app=work -n ${NAMESPACE}
            ;;
        3)
            log_cmd "kubectl logs -f deployment/controller-rl -n ${NAMESPACE}"
            kubectl logs -f deployment/controller-rl -n ${NAMESPACE}
            ;;
        4)
            log_cmd "kubectl logs -f deployment/controller-rl -n ${NAMESPACE} | grep 'STEP:'"
            kubectl logs -f deployment/controller-rl -n ${NAMESPACE} | grep "STEP:"
            ;;
        5)
            log_cmd "kubectl logs -f deployment/loadgen -n ${NAMESPACE}"
            kubectl logs -f deployment/loadgen -n ${NAMESPACE}
            ;;
        6)
            show_monitoring_commands
            ;;
        *)
            log_error "Invalid choice"
            exit 1
            ;;
    esac
}

# Function to show switch instructions
show_switch_instructions() {
    echo ""
    log_info "To switch between controllers:"
    echo ""
    
    echo -e "${YELLOW}Switch to Baseline Controller:${NC}"
    echo "  kubectl delete -f k8s/controller-rl.yaml -n ${NAMESPACE}"
    echo "  kubectl apply -f k8s/controller-baseline.yaml -n ${NAMESPACE}"
    echo "  kubectl logs -f deployment/controller-baseline -n ${NAMESPACE} | grep '[BASE]'"
    echo ""
    
    echo -e "${YELLOW}Switch back to RL Controller:${NC}"
    echo "  kubectl delete -f k8s/controller-baseline.yaml -n ${NAMESPACE}"
    echo "  kubectl apply -f k8s/controller-rl.yaml -n ${NAMESPACE}"
    echo "  kubectl logs -f deployment/controller-rl -n ${NAMESPACE} | grep 'STEP:'"
    echo ""
}

# Main execution
main() {
    log_info "Starting RL Controller deployment and monitoring..."
    echo ""
    
    check_prerequisites
    deploy_rl_controller
    show_status
    show_monitoring_commands
    show_switch_instructions
    
    # Ask if user wants to start monitoring
    echo ""
    read -p "Start interactive monitoring? (y/N): " start_monitor
    
    if [[ $start_monitor =~ ^[Yy]$ ]]; then
        start_monitoring
    else
        log_info "RL controller deployed successfully!"
        log_info "Use the monitoring commands above to observe the learning process"
    fi
}

# Handle script arguments
case "${1:-}" in
    "deploy")
        log_info "Deploying RL controller only..."
        check_prerequisites
        deploy_rl_controller
        show_status
        ;;
    "status")
        log_info "Showing deployment status..."
        show_status
        ;;
    "monitor")
        log_info "Starting monitoring..."
        start_monitoring
        ;;
    "switch")
        log_info "Showing switch instructions..."
        show_switch_instructions
        ;;
    "help"|"-h"|"--help")
        echo "Usage: $0 [command]"
        echo ""
        echo "Commands:"
        echo "  (no args)  - Full deploy and interactive monitoring"
        echo "  deploy     - Deploy RL controller only"
        echo "  status     - Show deployment status"
        echo "  monitor    - Start interactive monitoring"
        echo "  switch     - Show controller switching instructions"
        echo "  help       - Show this help message"
        echo ""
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
