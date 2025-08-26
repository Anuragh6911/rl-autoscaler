#!/bin/bash

# Log collection script for RL controller CSV data
# Copies CSV logs from controller pod to local artifacts directory

set -e  # Exit on any error

# Colors for output
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
NC='\033[0m' # No Color

# Configuration
NAMESPACE="rl-auto"
ARTIFACTS_DIR="./artifacts"
CSV_FILE="steps.csv"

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

# Function to get controller pod name
get_controller_pod() {
    local pod_name
    pod_name=$(kubectl get pods -n ${NAMESPACE} -l app=controller-rl -o jsonpath='{.items[0].metadata.name}' 2>/dev/null)
    
    if [[ -z "$pod_name" ]]; then
        log_error "No RL controller pod found in namespace '${NAMESPACE}'"
        log_info "Make sure the RL controller is deployed: kubectl get pods -n ${NAMESPACE} -l app=controller-rl"
        exit 1
    fi
    
    echo "$pod_name"
}

# Function to check if CSV file exists in pod
check_csv_exists() {
    local pod_name="$1"
    
    if kubectl exec -n ${NAMESPACE} "$pod_name" -- test -f "/var/log/rl/${CSV_FILE}" 2>/dev/null; then
        return 0
    else
        return 1
    fi
}

# Function to collect logs
collect_logs() {
    log_info "Collecting RL controller logs..."
    
    # Get controller pod name
    local pod_name
    pod_name=$(get_controller_pod)
    log_info "Found RL controller pod: ${pod_name}"
    
    # Create artifacts directory
    mkdir -p "${ARTIFACTS_DIR}"
    log_info "Created artifacts directory: ${ARTIFACTS_DIR}"
    
    # Check if CSV file exists
    if ! check_csv_exists "$pod_name"; then
        log_warning "CSV file '/var/log/rl/${CSV_FILE}' not found in pod"
        log_info "The controller may not have started logging yet, or no steps have been recorded"
        exit 1
    fi
    
    # Generate timestamped filename
    local timestamp
    timestamp=$(date +"%Y%m%d_%H%M%S")
    local local_csv_file="${ARTIFACTS_DIR}/rl_steps_${timestamp}.csv"
    
    # Copy CSV file from pod
    log_info "Copying CSV file from pod..."
    kubectl cp -n ${NAMESPACE} "${pod_name}:/var/log/rl/${CSV_FILE}" "${local_csv_file}"
    
    # Verify file was copied
    if [[ -f "$local_csv_file" ]]; then
        local line_count
        line_count=$(wc -l < "$local_csv_file")
        local file_size
        file_size=$(du -h "$local_csv_file" | cut -f1)
        
        log_success "CSV file copied successfully!"
        log_info "  Source: ${pod_name}:/var/log/rl/${CSV_FILE}"
        log_info "  Destination: ${local_csv_file}"
        log_info "  Lines: ${line_count} (including header)"
        log_info "  Size: ${file_size}"
        
        # Show first few lines as preview
        if [[ $line_count -gt 1 ]]; then
            echo ""
            log_info "Preview (first 5 lines):"
            head -n 5 "$local_csv_file"
        fi
        
        # Also create a symlink to latest
        local latest_link="${ARTIFACTS_DIR}/rl_steps_latest.csv"
        ln -sf "$(basename "$local_csv_file")" "$latest_link"
        log_info "Created symlink: ${latest_link} -> $(basename "$local_csv_file")"
        
    else
        log_error "Failed to copy CSV file"
        exit 1
    fi
}

# Function to show CSV info without copying
show_csv_info() {
    log_info "Checking CSV file status..."
    
    local pod_name
    pod_name=$(get_controller_pod)
    log_info "RL controller pod: ${pod_name}"
    
    if check_csv_exists "$pod_name"; then
        local line_count
        line_count=$(kubectl exec -n ${NAMESPACE} "$pod_name" -- wc -l "/var/log/rl/${CSV_FILE}" | cut -d' ' -f1)
        local file_size
        file_size=$(kubectl exec -n ${NAMESPACE} "$pod_name" -- du -h "/var/log/rl/${CSV_FILE}" | cut -f1)
        
        log_success "CSV file exists in pod"
        log_info "  Path: /var/log/rl/${CSV_FILE}"
        log_info "  Lines: ${line_count} (including header)"
        log_info "  Size: ${file_size}"
        
        # Show last few lines
        if [[ $line_count -gt 1 ]]; then
            echo ""
            log_info "Recent entries (last 3 lines):"
            kubectl exec -n ${NAMESPACE} "$pod_name" -- tail -n 3 "/var/log/rl/${CSV_FILE}"
        fi
    else
        log_warning "CSV file not found in pod"
        log_info "The controller may not have started logging yet"
    fi
}

# Function to tail CSV file in real-time
tail_csv() {
    log_info "Tailing CSV file in real-time..."
    
    local pod_name
    pod_name=$(get_controller_pod)
    log_info "RL controller pod: ${pod_name}"
    
    if check_csv_exists "$pod_name"; then
        log_info "Following CSV file (Ctrl+C to stop):"
        kubectl exec -n ${NAMESPACE} "$pod_name" -- tail -f "/var/log/rl/${CSV_FILE}"
    else
        log_warning "CSV file not found in pod"
        log_info "Waiting for CSV file to be created..."
        
        # Wait for file to be created
        while ! check_csv_exists "$pod_name"; do
            sleep 2
        done
        
        log_success "CSV file created, starting tail..."
        kubectl exec -n ${NAMESPACE} "$pod_name" -- tail -f "/var/log/rl/${CSV_FILE}"
    fi
}

# Main execution
main() {
    collect_logs
}

# Handle script arguments
case "${1:-}" in
    "collect"|"")
        # Default action - collect logs
        main
        ;;
    "info")
        log_info "Showing CSV file information..."
        show_csv_info
        ;;
    "tail")
        log_info "Tailing CSV file..."
        tail_csv
        ;;
    "help"|"-h"|"--help")
        echo "Usage: $0 [command]"
        echo ""
        echo "Commands:"
        echo "  collect (default) - Copy CSV file from controller pod to ./artifacts/"
        echo "  info              - Show CSV file status without copying"
        echo "  tail              - Tail CSV file in real-time"
        echo "  help              - Show this help message"
        echo ""
        echo "The CSV file contains columns: ts,p95,p95_next,n,action,n_next,reward,eps"
        echo ""
        ;;
    *)
        log_error "Unknown command: $1"
        log_info "Use '$0 help' for usage information"
        exit 1
        ;;
esac
