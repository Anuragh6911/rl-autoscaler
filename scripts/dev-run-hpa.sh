#!/bin/bash

# HPA deployment and monitoring script
# Deploys HPA-based autoscaling workload for comparison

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
    
    # Check if metrics server is available
    if ! kubectl top nodes >/dev/null 2>&1; then
        log_warning "Metrics server may not be available"
        log_info "HPA requires metrics server for CPU utilization"
        log_info "In kind, this should be available by default"
    fi
    
    log_success "Prerequisites check passed"
}

# Function to deploy HPA workload
deploy_hpa_workload() {
    log_info "Deploying HPA workload and autoscaler..."
    
    # Remove any existing RL/baseline controllers to avoid confusion
    if kubectl get deployment controller-rl -n ${NAMESPACE} >/dev/null 2>&1; then
        log_warning "RL controller is running - consider stopping it to avoid confusion"
        log_info "Run: kubectl delete -f k8s/controller-rl.yaml -n ${NAMESPACE}"
    fi
    
    if kubectl get deployment controller-baseline -n ${NAMESPACE} >/dev/null 2>&1; then
        log_warning "Baseline controller is running - consider stopping it to avoid confusion"
        log_info "Run: kubectl delete -f k8s/controller-baseline.yaml -n ${NAMESPACE}"
    fi
    
    # Deploy HPA workload
    kubectl apply -f k8s/hpa-comparison.yaml -n ${NAMESPACE}
    
    log_success "HPA workload deployment applied"
    
    # Wait for deployment to be ready
    log_info "Waiting for HPA workload to be ready..."
    kubectl wait --for=condition=available deployment/work-deploy-hpa -n ${NAMESPACE} --timeout=60s
    
    # Wait for HPA to initialize
    log_info "Waiting for HPA to initialize..."
    sleep 10
    
    log_success "HPA workload is ready!"
}

# Function to show HPA status
show_hpa_status() {
    log_info "HPA Status:"
    echo ""
    
    log_cmd "kubectl get hpa -n ${NAMESPACE}"
    kubectl get hpa -n ${NAMESPACE} || log_warning "No HPA found"
    echo ""
    
    log_cmd "kubectl get deployments -l app=work-hpa -n ${NAMESPACE}"
    kubectl get deployments -l app=work-hpa -n ${NAMESPACE}
    echo ""
    
    log_cmd "kubectl get pods -l app=work-hpa -n ${NAMESPACE}"
    kubectl get pods -l app=work-hpa -n ${NAMESPACE}
    echo ""
    
    # Show HPA details if it exists
    if kubectl get hpa work-hpa -n ${NAMESPACE} >/dev/null 2>&1; then
        log_info "HPA Details:"
        kubectl describe hpa work-hpa -n ${NAMESPACE}
        echo ""
    fi
}

# Function to show monitoring commands
show_monitoring_commands() {
    echo ""
    log_info "HPA Monitoring Commands:"
    echo ""
    
    echo -e "${CYAN}# Watch HPA and pods:${NC}"
    echo "watch kubectl get hpa,pods -l app=work-hpa -n ${NAMESPACE}"
    echo ""
    
    echo -e "${CYAN}# Monitor CPU utilization:${NC}"
    echo "kubectl top pods -l app=work-hpa -n ${NAMESPACE}"
    echo ""
    
    echo -e "${CYAN}# Watch HPA scaling events:${NC}"
    echo "kubectl get events -n ${NAMESPACE} --field-selector involvedObject.name=work-hpa -w"
    echo ""
    
    echo -e "${CYAN}# Monitor load generator:${NC}"
    echo "kubectl logs -f deployment/loadgen-hpa -n ${NAMESPACE}"
    echo ""
    
    echo -e "${CYAN}# Describe HPA for detailed status:${NC}"
    echo "kubectl describe hpa work-hpa -n ${NAMESPACE}"
    echo ""
    
    echo -e "${YELLOW}# Create HPA metrics CSV:${NC}"
    echo "# See docs/hpa-comparison.md for monitoring script"
    echo ""
}

# Function to start interactive monitoring
start_monitoring() {
    log_info "Starting interactive HPA monitoring..."
    echo ""
    
    echo "Choose monitoring option:"
    echo "1) Watch HPA and pods"
    echo "2) Monitor CPU utilization"  
    echo "3) Watch HPA events"
    echo "4) Monitor load generator"
    echo "5) Show HPA details"
    echo "6) Show all commands and exit"
    echo ""
    
    read -p "Enter choice (1-6): " choice
    echo ""
    
    case $choice in
        1)
            log_cmd "watch kubectl get hpa,pods -l app=work-hpa -n ${NAMESPACE}"
            watch kubectl get hpa,pods -l app=work-hpa -n ${NAMESPACE}
            ;;
        2)
            log_info "Monitoring CPU utilization (Ctrl+C to stop):"
            while true; do
                echo "$(date): $(kubectl top pods -l app=work-hpa -n ${NAMESPACE} 2>/dev/null || echo 'Metrics not available')"
                sleep 5
            done
            ;;
        3)
            log_cmd "kubectl get events -n ${NAMESPACE} --field-selector involvedObject.name=work-hpa -w"
            kubectl get events -n ${NAMESPACE} --field-selector involvedObject.name=work-hpa -w
            ;;
        4)
            log_cmd "kubectl logs -f deployment/loadgen-hpa -n ${NAMESPACE}"
            kubectl logs -f deployment/loadgen-hpa -n ${NAMESPACE}
            ;;
        5)
            log_cmd "kubectl describe hpa work-hpa -n ${NAMESPACE}"
            kubectl describe hpa work-hpa -n ${NAMESPACE}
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

# Main execution
main() {
    log_info "Starting HPA workload deployment and monitoring..."
    echo ""
    
    check_prerequisites
    deploy_hpa_workload
    show_hpa_status
    show_monitoring_commands
    
    # Ask if user wants to start monitoring
    echo ""
    read -p "Start interactive monitoring? (y/N): " start_monitor
    
    if [[ $start_monitor =~ ^[Yy]$ ]]; then
        start_monitoring
    else
        log_info "HPA workload deployed successfully!"
        log_info "Use the monitoring commands above to observe HPA scaling behavior"
    fi
}

# Handle script arguments
case "${1:-}" in
    "deploy")
        log_info "Deploying HPA workload only..."
        check_prerequisites
        deploy_hpa_workload
        show_hpa_status
        ;;
    "status")
        log_info "Showing HPA status..."
        show_hpa_status
        ;;
    "monitor")
        log_info "Starting monitoring..."
        start_monitoring
        ;;
    "help"|"-h"|"--help")
        echo "Usage: $0 [command]"
        echo ""
        echo "Commands:"
        echo "  (no args)  - Full deploy and interactive monitoring"
        echo "  deploy     - Deploy HPA workload only"
        echo "  status     - Show HPA status"
        echo "  monitor    - Start interactive monitoring"
        echo "  help       - Show this help message"
        echo ""
        echo "See docs/hpa-comparison.md for detailed usage guide."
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
