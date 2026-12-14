<!-- Keep a Changelog guide -> https://keepachangelog.com -->

# KubernetesWithSSH Changelog

## [Unreleased]

## [1.2.0] - 2026-12-14

### Added
- Tail log files from pods and save per-profile, namespace, and workload log-file targets.
- Open interactive pod terminals in the IDE over pooled SSH sessions.
- Edit resource YAML in the IDE, with Kubernetes-generated metadata removed and optional server-side dry-run validation.
- Apply Kubernetes manifests by dropping YAML files into the resource explorer.
- Delete the selected resource from the resource explorer with the Delete key and a confirmation prompt.

### Improved
- More reliable SSH session reuse, profile-change invalidation, authentication handling, and channel cleanup.
- Clearer resource-operation errors and improved log-viewer behavior.

## [1.1.0] - 2026-11-23

### Added
- **Multi-Pod Tail Logs Viewer**: Dedicated tab for continuous log streaming with concurrent multi-pod support, color-coded identifiers, pause/resume controls, configurable tail depth, follow mode, timestamps, and real-time search with match highlighting.
- **Resource Explorer**: Comprehensive Kubernetes resource management including Pods, Services, Ingresses, ConfigMaps, Secrets, Deployments, StatefulSets, DaemonSets, Jobs, CronJobs, PVCs, and Events with dedicated viewers and inspectors.
- **Custom Kubectl Console**: Interactive terminal for executing arbitrary kubectl commands over SSH with command history, snippet presets, output search/filtering, and execution metrics.
- **Docker Images Explorer**: Browse, search, tag, and manage remote Docker images directly from the IDE with support for creating tags, changing tags, inspecting, and deleting images.
- **SSH Profile Management**: Configure and manage multiple SSH profiles with password and private key authentication, test connections, and switch profiles from the tool window.
- **Deployment Editor**: Full interactive YAML/JSON manifest editor with dry-run validation, replica scaling, container image updates, and rollout management.
- **Pod Terminal**: Interactive terminal session inside any pod with container/shell selectors, PTY streaming, ANSI colors, and quick command execution.
- **Auto-Refresh**: 5-second background refresh for pods and Docker images with selection retention.
- **Namespace Switching**: Discover and switch between all available namespaces in the remote cluster.
- **Quick Jump**: One-click navigation from pod to Docker Images tab with automatic search filtering.

### Improved
- Enhanced pod status monitoring with color-coded indicators for Running, Pending, CrashLoopBackOff, Terminating, and Completed states.
- Non-blocking asynchronous execution to keep IDE responsive during all operations.
- Intelligent table row selection retention during auto-refresh cycles.

### Fixed
- Various connection stability improvements for SSH session handling.
- Better error handling and user feedback for failed operations.
