# Changelog

This changelog tracks milestone-level evolution of EdgeNetSwitch, a C++20 Linux
networking runtime for simulating embedded network systems. It focuses on
architectural intent, operational behavior, and correctness boundaries. Trivial cleanup,
formatting, and incidental documentation changes are intentionally omitted.

Version headings describe engineering milestones; they do not by themselves
establish a Git tag or a published release. The existing undated convention is
retained: integration commits and experiment timestamps are not release dates.

## Evolution Overview

EdgeNetSwitch evolves in clear architectural phases:

- `v1.0.0` through `v1.4.0` establish the deterministic runtime core, lifecycle events, read-only control plane, and stable protocol semantics.
- `v1.5.0` through `v1.6.0` isolate observability from runtime timing by moving telemetry persistence and export behind bounded asynchronous handoff.
- `v1.7.0` through `v1.8.1` introduce the packet pipeline first as a synthetic data-plane model, then as controlled real UDP ingress.
- `v1.8.2` through `v1.8.5` mature the system under operational pressure with interpretable telemetry, JSON control responses, bounded admission, explicit backpressure, and documented concurrency semantics.
- `v1.8.7` elevates the packet path from observable behavior to a formally auditable correctness model with lifecycle-based accounting.
- `v1.8.8` adds deterministic failure injection on top of that lifecycle model, with explicit drop-reason mapping and overload validation.
- `v1.8.9` closes the replay determinism architecture by validating replayed executions against observable terminal history.
- `v1.9.0` integrates deterministic switching semantics into the runtime path, connecting control-plane packet injection, MAC learning, forwarding decisions, and MAC table inspection through the existing event architecture.
- The historical `v1.9.1` entry covers topology-demo expansion and the subsequent file descriptor lifecycle work before v1.9.2; its tag/content mismatch is recorded in that entry.
- `v1.9.2` adds runtime ingress latency instrumentation and compares blocking UDP ingress with non-blocking polling behavior, including idle-poll visibility and sanitizer-enabled validation.
- `v1.9.3` migrates UDP and control-plane readiness into an `epoll` event loop with handler-based dispatch, bounded UDP draining, and `eventfd` shutdown wakeup.
- `v1.9.4` makes daemon shutdown signal-aware by recording typed shutdown reasons, distinguishing `SIGINT` from `SIGTERM`, and keeping signal handling inside a minimal `sig_atomic_t` boundary.
- `v1.9.5` introduces the transport backend layer, routing forwarding decisions through `TransportManager` and per-port `PortBackend` implementations with runtime transmit counters.
- `v1.9.6` completes the multi-endpoint UDP ingress architecture with endpoint-based configuration, centralized ingress lifecycle ownership, shared UDP-ingress lifecycle identity, and end-to-end forwarding validation.
- `v1.9.7` exposes the Linux UDP receive path through `recvmsg()` flags and ancillary metadata, kernel receive timestamps, receive-queue drop and socket-buffer visibility, kernel-to-userspace timing, explicit truncation, MTU/fragmentation investigation, and bounded ingress under pressure.
- `v1.9.8` explores the Linux packet path below the UDP socket boundary through AF_PACKET, TAP/TUN, Linux bridge, and receive-scaling experiments while keeping the production runtime architecture unchanged.
- `v2.0` hardens lifecycle/shutdown, telemetry, synchronization, lifecycle accounting, and operational health, with failure/recovery regressions on the existing packet architecture.
- `v2.5` validates native ARM64 compilation and Debian ARM64/QEMU deployment with systemd, real UDP forwarding, control access, and file telemetry.
- `v3.0` integrates the runtime into a custom Yocto image and validates automatic service startup and operation on ARM64 QEMU.

The system evolves from a deterministic simulation core into an embedded Linux networking platform with explicit boundaries for concurrency, observability, and network behavior.

## [v3.0] - Yocto Layer Integration

### Added

- Added the `meta-edgenetswitch` layer for Yocto 6.0 (Wrynose) with BitBake recipes for `edgenetswitch` and `edgenetswitch-image`. The image extends `core-image-minimal` with the application and `iproute2`.
- Packaged `/usr/bin/EdgeNetSwitchDaemon`, `/etc/edgenetswitch/edgenetswitch.json`, and `edgenetswitch.service` in an IPK with a systemd preset for automatic startup. A `config` symlink in the service working directory, `/var/lib/edgenetswitch`, preserves relative configuration lookup.
- Added the [Yocto/QEMU Quickstart](docs/guides/yocto-qemu-quickstart.md) covering build setup, image generation, boot, runtime checks, and disk refresh.

### Changed

- Made Catch2 conditional on `BUILD_TESTING` and added a CMake install rule using `GNUInstallDirs`. The application recipe builds in Release mode with tests and sanitizers disabled. The nlohmann_json submodule remains required.

### Validated

- Generated the ARM64 Linux kernel and compressed EXT4 root filesystem for `qemuarm64`. Verified the package contents and image manifest, then booted the image in QEMU.
- Confirmed automatic systemd startup on both the initial boot and a second boot after poweroff. The `EdgeNetSwitchDaemon` CLI reported `RUNNING` and `HEALTHY` over the UNIX socket. Telemetry samples appeared in `/var/lib/edgenetswitch/telemetry.log`.
- Sent one UDP datagram through QEMU port forwarding. The daemon reported one ingress event, one processed packet, one flood decision, and one successful transmission with no drops or send failures. Destination-peer reception was not independently verified.
- Restarted the service twice and confirmed healthy operation with new PIDs. A controlled `SIGTERM` shutdown returned exit status 0, released all tracked descriptors, and removed the control socket.
- Rebuilt the image incrementally. Of 5,147 tasks, 5,124 required no re-execution and the remaining 23 succeeded. Independent bit-for-bit reproducibility remains unverified.

### Engineering Notes

- The build uses `externalsrc` with a local checkout. OpenEmbedded-Core accepted [`reproducible: exclude .git from youngest-file timestamp discovery`](https://git.openembedded.org/openembedded-core/commit/?id=75cfdaea00fd56d59cc121695e43d20873c12d4a) to keep mutable Git metadata out of `SOURCE_DATE_EPOCH` discovery. The pinned Yocto 6.0 revision still requires the local correction.
- The QEMU development image uses passwordless root serial login and runs the service as root. Production security hardening and custom kernel modules are outside this milestone.

See the [v3.0 development notes](docs/development/v3.0-yocto-integration.md) for build and runtime evidence.

## [v2.5] - ARM64 / QEMU / systemd Integration

Deployment validation is documented in the v2.5 development journal. 
No release date is assigned here; Git tags and release publication status are maintained separately.

### Validated

- Compiled a Linux Release executable natively inside an ARM64 Ubuntu development container and verified its ARM64 ELF format. This was native ARM64 compilation, not validation of a cross-compilation toolchain.
- Deployed and ran the executable on Debian ARM64 under QEMU with HVF acceleration on an Apple Silicon macOS host.
- Integrated a systemd service configured for an unprivileged guest user; verified automatic startup after guest reboot, manual service restart, UNIX-domain control access, and `RUNNING` / `HEALTHY` status.
- Exercised the existing two-endpoint UDP configuration through real guest-loopback ingress, broadcast flooding, MAC learning, known-unicast forwarding, and delivery to independent UDP receivers. Synthetic injection was tested separately; it was not the evidence for UDP reception.
- Verified real UDP ingress-to-egress delivery while the daemon was managed by systemd. The separate known-unicast forwarding-decision evidence comes from the manual-runtime experiments.
- Observed `SIGTERM`-controlled shutdown, worker termination, socket cleanup, and no remaining active descriptor records in `FdRegistry`.
- Observed new file telemetry samples after controlled shutdown and confirmed runtime health after starting the service again. File contents and growth established exporter output independently of the `HEALTHY` response.

### Fixed

- Corrected ownership of the deployed `telemetry.log` after a root-owned file prevented the service account from opening it. This was a deployment-permission correction, not an application-code change.

### Engineering Notes

- The unit defines `Restart=on-failure`; automatic crash recovery was not experimentally validated. Shutdown observations do not establish a time bound under every load or I/O condition, and buffered append/flush output does not establish `fsync()`-level or power-loss durability.
- This milestone validates UDP-backed switching simulation with MAC fields in a textual packet format. TAP, AF_PACKET, Linux bridge experiments, and physical Ethernet forwarding were not integrated into this deployment.
- The validated guest is Debian ARM64. This milestone deferred custom Yocto image generation and BitBake integration to v3.0. A complete clean-machine Quickstart run remains unverified.

See the [v2.5 development journal](docs/development/v2.5-arm64-qemu-systemd-integration.md)
for experiment evidence and limits, and the [ARM64/QEMU Quickstart](docs/guides/arm64-qemu-quickstart.md)
for deployment and validation procedures.

## [v2.0] - Runtime Maturity

Integrated into `main` at `c44a320`, following runtime fixes, regression coverage,
and development/release documentation. No v2.0 Git tag was present in the audited
checkout; this entry records completed implementation without assigning a release date.

### Added

- Added `OperationalHealth` separately from lifecycle `RuntimeState`, exposing `Healthy`, `Degraded`, `Overloaded`, and `ShuttingDown` through runtime snapshots and status commands.
- Added packet queue depth, capacity, high-water mark, and forwarding-decision counters so current pressure and switching decisions can be inspected independently of terminal packet outcomes.

### Changed

- Made packet and telemetry shutdown explicitly close admission, drain accepted/retained work, and join owning workers, with destructor cleanup as a fallback. Daemon teardown quiesces ingress/control producers while keeping observers alive through packet drain.
- Hardened the existing bounded asynchronous telemetry pipeline's admission and shutdown contracts while retaining the v1.6.0 drop-oldest policy and dropped-sample accounting.
- Compressed completed lifecycle history into merged ranges instead of permanently retaining one entry per completed packet under normal monotonic lifecycle generation.

### Fixed

- Synchronized worker stop transitions with condition-variable wait predicates to prevent lost shutdown wakeups; closed control admission during teardown and preserved epoll stop requests made before `run()`.
- Synchronized MAC-table access and transport-counter snapshots for control readers.
- Unified lifecycle generation across UDP and synthetic control ingress. Replaced aggregate subtraction with active-ID pending tracking so pre-ingress drops, reused packet IDs, duplicate terminals, and terminal-before-ingress callbacks do not corrupt another lifecycle's accounting.
- Preserved distinct serialized drop reasons, corrected packet-stats text separators, and attributed transport results to the requested egress port even when a backend returned another port ID.
- Populated heartbeat silence consistently and evaluated health before refreshing the next heartbeat, preventing a delayed tick from masking a timeout. Overload health now reflects new overflow or current saturation rather than remaining set after a historical drop.
- Rejected newly entering packet callbacks before failure injection after processor stop, preventing new injected terminal events from a stopped processor.

### Validated

- The release document records 22/22 Linux CTest targets passing; the development record reports 22/22 in the final AddressSanitizer/UndefinedBehaviorSanitizer runs.
- Extended lifecycle, queue-pressure, control-admission, accounting, health, and exporter-isolation coverage; verified later work still completes after exporter exceptions, injected packet failures, and fake transport failure statuses. Existing failure-injection and replay tests remained part of regression validation.

### Engineering Notes

- Producer quiescence remains required: `PacketProcessor::stop()` is not a global barrier for already-running bus callbacks. Range compression is not a fixed memory bound for indefinitely sparse lifecycle IDs.
- Transport recovery tests use fake backend statuses, not real OS failure/recovery of the same backend. The executed regressions and sanitizer runs do not prove every concurrency interleaving or universal shutdown timing.

See the [v2.0 release document](docs/releases/v2.0-runtime-maturity.md) for runtime
contracts and the [v2.0 development record](docs/development/v2.0-runtime-maturity.md)
for rationale, regression evidence, and remaining boundaries.

## [v1.9.8] - Linux Packet Path Exploration

Tagged experimental milestone (`v1.9.8`); the tools and observations remain separate from daemon integration.

### Added
- Added an isolated AF_PACKET observer for comparing `SOCK_RAW` and `SOCK_DGRAM` packet representations.
- Added a minimal UDP receiver observer for validating application-payload delivery through a normal UDP socket.
- Added TAP and TUN experiments for observing Layer-2 Ethernet frames and Layer-3 IP packets through virtual network interfaces.
- Added a structured development note that preserves experiment setup, failed attempts, recorded output, corrections, and final findings.

### Validated
- Validated Ethernet-header visibility with AF_PACKET `SOCK_RAW` and the absence of that header with AF_PACKET `SOCK_DGRAM`.
- Validated that the recorded IPv4 `SOCK_DGRAM` buffer began with `0x45` and was 14 bytes shorter than the corresponding raw Ethernet frame.
- Validated that a normal UDP socket delivered the 15-byte `hello-af-packet` application payload while the corresponding AF_PACKET observation recorded a 57-byte frame.
- Validated TAP Layer-2 delivery through observed IPv6 and ARP EtherTypes.
- Validated TUN Layer-3 delivery through directly observed IPv6 and IPv4 version fields.
- Validated Linux bridge forwarding and controlled dynamic source-MAC learning through FDB before/after observations.
- Inspected veth receive queues and recorded disabled RPS/RFS configuration for the observed queue.

### Engineering Notes
- The experiment tools remain isolated under `tools/experiments/` and do not change the production runtime path.
- The recorded AF_PACKET observer output directly proves MAC visibility, IPv4 EtherType, UDP protocol identification, and frame length; UDP header fields and payload extraction are supported by the frame-size calculation, `tcpdump`, and normal UDP receiver observations rather than separate observer output.
- AF_PACKET remains part of the Linux kernel networking stack and is not treated as a kernel-bypass mechanism.
- The devcontainer/veth environment exposes configuration surfaces but does not validate real multi-queue hardware RSS or multi-core receive performance.

See the [Linux packet path exploration record](docs/development/v1.9.8-linux-packet-path-exploration.md) for detailed evidence.

## [v1.9.7] - Kernel Packet Path Visibility

### Added
- Added kernel receive timestamp visibility through `SO_TIMESTAMPNS` and `SCM_TIMESTAMPNS`.
- Added UDP receive-queue drop visibility through `SO_RXQ_OVFL`.
- Added kernel-to-userspace receive interval tracking.
- Added optional kernel receive metadata to `Packet` and last-observed values to `PacketStats` and `packet-stats`.
- Added per-ingress socket receive-buffer observability through `SO_RCVBUF` and `IngressSocketSnapshot`.
- Added `ingress-stats` inspection for logical switch port, listen port, file descriptor, and receive-buffer value.
- Added `PacketDropReason::DatagramTruncated` with corresponding runtime drop accounting.

### Changed
- Migrated UDP receive handling from `recvfrom()` to `recvmsg()` so output message flags and ancillary/control data are available to the runtime.
- Renamed the receive result model from packet-processing terminology to socket receive-status terminology.
- Changed `MSG_TRUNC` handling so a truncated UDP receive terminates at the receive layer before packet parsing and application validation.
- Replaced the unnamed 1024-byte receive array with `UDP_RECEIVE_BUFFER_SIZE = 2048` while preserving `MAX_PAYLOAD_SIZE = 512` as a distinct application policy.
- Kept receive-buffer state at ingress/socket scope instead of attaching it to individual `Packet` objects.
- Kept monotonic runtime timing separate from realtime timing used for comparison with the kernel receive timestamp.

### Validated
- Validated normal UDP reception after the `recvmsg()` migration.
- Validated `SCM_TIMESTAMPNS` extraction and propagation into runtime packet statistics.
- Validated positive `SO_RXQ_OVFL` observations under receive pressure.
- Validated `SO_RCVBUF` visibility for both configured ingress sockets through `ingress-stats`.
- Validated `MSG_TRUNC` detection and terminal `datagram_truncated` accounting.
- Validated `MSG_CTRUNC` under deliberately insufficient ancillary-data capacity while the UDP payload continued through the pipeline.
- Validated that a complete UDP message larger than the application payload policy could be received without `MSG_TRUNC` and then rejected as `payload_too_large`.
- Validated the MTU-1500 veth/network-namespace path and captured two related IPv4 fragments with `tcpdump`; `recvmsg()` received one complete 1861-byte UDP payload without `MSG_TRUNC`.
- Validated kernel-to-userspace receive timing under normal traffic and observed a significant increase under burst pressure.
- Validated activation of the existing 256-datagram per-dispatch receive budget under burst traffic and observed the still-readable level-triggered UDP fd being reported again after the budget boundary.
- Validated that a second ingress endpoint could be received and processed while the first endpoint remained under load; the marker experiment did not prove immediate processing after a particular `receive budget exhausted` event.

### Engineering Notes
- `recvmsg()` is the receive boundary that provides UDP payload bytes together with receive flags and ancillary metadata required by the runtime.
- The milestone makes three distinct conditions explicit: IPv4 fragmentation is an IP/MTU behavior, `MSG_TRUNC` is a userspace UDP receive-buffer capacity condition, and `payload_too_large` is an EdgeNetSwitch application validation policy.
- `SO_RCVBUF` remains socket-scoped and is exposed through ingress-level runtime state.
- Kernel receive timestamps and existing runtime monotonic timing remain in separate clock domains.
- The 256-datagram limit is bounded ingress draining through a per-dispatch receive budget, not network traffic pacing.
- Under the recorded burst pressure, receive-queue drops became visible and the measured kernel-to-userspace receive interval increased. The pressure and two-endpoint experiments did not reveal a need for a new ingress architecture change.

See the [kernel packet path visibility record](docs/development/1.9.7-kernel-packet-path-visibility.md) for detailed evidence.

## [v1.9.6] - Multi-Endpoint UDP Ingress Architecture

### Added
- Added endpoint-based UDP configuration. Each logical switch port now has an independent `listen` endpoint for ingress and `peer` endpoint for egress.
- Added `IngressManager` as the owner of configured ingress endpoint lifecycles.
- Added support for multiple ingress endpoint pairs, with one `UdpReceiver` and one `UdpReadyHandler` per configured endpoint.
- Added one runtime-owned `LifecycleIdGenerator` shared by every UDP ingress endpoint, keeping lifecycle IDs unique across configured UDP receivers. Control-plane synthetic IDs were unified with this generator in v2.0.
- Added source and destination MAC parsing to `PacketParser` for the UDP packet wire format.
- Added `UdpPortBackend` wire serialization for packet ID, source MAC, destination MAC, and payload.

### Changed
- Moved UDP receiver creation, readiness-handler registration, socket lifecycle, and shutdown cleanup out of `main.cpp` and into `IngressManager`.
- `UdpReceiver` now receives its logical switch-port assignment from endpoint configuration and records that port on accepted packets.
- Runtime startup now creates and registers one `UdpPortBackend` per configured logical switch port using the endpoint's peer address.
- UDP transport now preserves packet identity and MAC-address context across the egress wire format so a receiving runtime can parse the same switching metadata.
- Removed the temporary receiver-side UDP echo path; egress now belongs to the forwarding/transport pipeline.

### Validated
- Validated unknown-unicast flooding to every active egress port except the ingress port.
- Validated learning-switch behavior from initial flooding through known-unicast return forwarding without a second flood.
- Validated MAC table aging by expiring a learned destination and observing the runtime return to flooding.
- Validated packet ingress across multiple UDP endpoints with globally unique, strictly increasing lifecycle IDs.
- Validated the complete UDP ingress, packet processing, switching, transport dispatch, and terminal processed-event pipeline.
- Validated packet ID, lifecycle ID, payload, MAC-address, forwarding-event, backend-dispatch, and transport-counter integrity across the runtime path.

### Engineering Notes
- `IngressManager` owns endpoint lifetimes but does not replace the packet path; receivers continue to publish accepted packets through `MessagingBus`.
- Packet ID remains wire-visible packet identity. `lifecycle_id` remains runtime-owned execution identity and is assigned from the shared generator when a UDP packet enters the runtime.
- Endpoint configuration keeps ingress and egress concerns explicit: `listen` selects the local receive socket, while `peer` selects the remote address used by `UdpPortBackend`.

See the [multi-endpoint UDP development record](docs/development/multi-endpoint-udp-ingress.md) for detailed evidence.

## [v1.9.5] - Transport Backend Integration

### Added
- Added the transport backend architecture as the runtime boundary between switching decisions and packet transmission.
- Added `PortBackend` as the per-port transmit interface used by transport implementations.
- Added `TransportManager` as the owner and dispatcher for registered port backends.
- Added `VirtualPortBackend` for simulated transmit paths that preserve the backend contract without using a real socket.
- Added `UdpPortBackend` for Linux UDP socket transmission to configured endpoint addresses.
- Added `TransportCounters` for runtime transmit accounting: successful packets, transmitted bytes, failed sends, unavailable backends, down ports, and invalid packets.
- Added the `transport-stats` and `transport-stats:json` control commands for inspecting transport counters through the existing UNIX-socket control plane.
- Added transport logging for dispatch results, unavailable backends, rejected transmissions, failed sends, virtual transmit calls, and UDP socket sends.
- Added unit coverage for `TransportManager` counters and forwarding integration through the packet runtime path.

### Changed
- Forwarding decisions now execute through transport backends. `PacketProcessor` sends each egress port from a `ForwardingDecision` through `TransportManager::transmit()`.
- Drop decisions and forwarding decisions with no egress ports do not dispatch to transport backends.
- Transport lifecycle ownership is explicit: `TransportManager` owns registered backends, and UDP transport sockets are owned through the existing RAII `FileDescriptor` model.
- Runtime socket ownership remains visible to descriptor lifecycle tracking because `UdpPortBackend` creates its socket through the `FdRegistry`-aware descriptor wrapper.

### Validated
- Validated forwarding integration for known-unicast dispatch, flood dispatch, and drop decisions that must not transmit.
- Validated `TransportManager` counter updates for successful transmit, unavailable backend, down port, invalid packet, send failure, and counter reset.
- Validated runtime wiring with the daemon using a `TransportManager` and `UdpPortBackend` registered for a UDP egress endpoint.

### Engineering Notes
- The transport layer keeps switching policy separate from transmit mechanics: `SwitchForwardingEngine` computes the decision, while `TransportManager` owns backend lookup, dispatch, and counters.
- `UdpPortBackend` owns its UDP socket with RAII semantics and returns explicit `TransmitResult` status values instead of hiding native send failures.
- Transport observability follows the existing control-plane model; `transport-stats` is a read-only runtime view and does not bypass normal packet or forwarding paths.

See the [transport backend development record](docs/development/v1.9.5-transport-backend.md) for detailed evidence.

## [v1.9.4] - Signal-Aware Runtime Shutdown

### Added
- Added `ShutdownReason` as the typed runtime model for shutdown origin.
- Added `ShutdownRequest` as the request/query abstraction for shutdown state.
- Added shutdown reason string conversion support through `toString(ShutdownReason)`.
- Added shutdown reason visibility in runtime logs.
- Added the [v1.9.4 signal shutdown investigation](docs/investigations/v1.9.4-signal-runtime-investigation.md).

### Changed
- Replaced legacy global stop-flag usage in the daemon loop with `ShutdownRequest`.
- Reworked signal-aware shutdown so the signal handler only records the received signal in `volatile sig_atomic_t`.
- Moved typed shutdown request mutation into normal runtime context.
- Replaced `signal()` / `std::signal` usage with `sigaction()` for explicit Linux signal handler registration.
- Differentiated `SIGINT` shutdown as `SignalInterrupt` and `SIGTERM` shutdown as `SignalTerminate`.

### Validated
- Observed controlled shutdown through the existing daemon shutdown path in the recorded signal experiments.
- Validated the `SIGINT` shutdown path with `Ctrl+C` and confirmed `SignalInterrupt` logging.
- Validated the `SIGTERM` shutdown path with `kill -TERM <pid>` and confirmed `SignalTerminate` logging.

### Engineering Notes
- The signal handler does not perform runtime orchestration or touch complex runtime objects.
- `volatile sig_atomic_t` is used only as the minimal signal-safe handoff point; it is not treated as a general synchronization primitive.
- Shutdown latency remains tied to the daemon tick cadence. In the documented `tick_ms=5000` experiment, shutdown proceeded when the next loop iteration observed the recorded signal.
- This milestone adds shutdown reason observability without replacing the v1.9.3 epoll/eventfd shutdown wakeup architecture.

## [v1.9.3] - Epoll Event Loop and Shutdown Wakeup

### Added
- Added an `epoll`-based event loop for readiness-driven runtime I/O.
- Added an epoll handler abstraction so descriptor-specific work is dispatched through `IEpollHandler`.
- Added readiness-driven UDP processing through `UdpReadyHandler` and non-blocking receive handling.
- Added `eventfd` wakeup integration through the shutdown event source and `ShutdownWakeupHandler`.
- Added control-plane readiness handling for the UNIX control listener through the epoll loop.

### Improved
- Improved UDP receive behavior by draining the receive queue after readiness up to a fixed per-wakeup budget.
- Improved shutdown behavior by waking `epoll_wait()` explicitly instead of relying on timeout expiry or unrelated descriptor readiness.
- Improved runtime responsiveness by removing idle polling from the active epoll runtime path.
- Improved packet-path benchmark methodology by rerunning ingress measurements under equivalent logging conditions.

### Investigation
- Reran the v1.9.3 ingress benchmarks after epoll integration.
- Identified packet-path logging as a dominant benchmark variable in the earlier comparison.
- Confirmed that blocking `recvfrom()`, non-blocking polling, and epoll readiness landed in the same throughput class when measured under equivalent `warn` logging conditions.
- Kept epoll as the preferred runtime architecture even though blocking `recvfrom()` was slightly faster in the single-socket burst benchmark, because epoll removes idle polling, supports coordinated multi-descriptor readiness, and integrates deterministic shutdown wakeup.

See the [epoll runtime investigation](docs/investigations/v1.9.3-epoll-runtime-investigation.md) for detailed evidence.

## [v1.9.2] - Blocking vs Non-Blocking Runtime Analysis

### Added
- Added `nowNs()` runtime timing support using `std::chrono::steady_clock`.
- Added `ingress_timestamp_ns` to `Packet` for accepted-packet latency measurement.
- Added ingress-to-processed latency accounting to `PacketStats`, including total latency, maximum latency, and latency sample counts.
- Added latency visibility through `packet-stats` and `packet-stats:json`.
- Added `idle_polls` observability for non-blocking polling mode.
- Added optional sanitizer build infrastructure through `EDGENETSWITCH_ENABLE_SANITIZERS` and `EDGENETSWITCH_ENABLE_ASSERTIONS`.

### Changed
- Instrumented UDP ingress immediately after successful `recvfrom()` so runtime packets carry monotonic ingress timestamps.
- Added non-blocking UDP socket experimentation using `O_NONBLOCK` via `fcntl()`.
- Compared blocking ingress behavior against non-blocking polling under periodic and sustained ingress traffic.
- Documented the runtime tradeoff between blocking wait behavior and aggressive polling.

### Validated
- Runtime tests passed under ASan/UBSan instrumentation.
- Blocking periodic ingress preserved stable lifecycle accounting with `processing_gap = 0`, `duplicate_events = 0`, and no drops in the measured runs.
- Sustained burst ingress kept the runtime operational while exposing transient processing gaps and tail-latency variation.
- Non-blocking polling reduced periodic ingress latency but produced high `idle_polls` counts while idle.

### Engineering Notes
- Latency metrics measure successful UDP ingress observation to `PacketProcessed` completion for accepted packets. Dropped paths are not included in the processing-latency sample.
- `idle_polls` makes busy polling cost visible through normal runtime metrics instead of leaving it implicit.
- The release establishes the baseline needed before readiness-based ingress work such as `epoll`.
- Lifecycle correctness remained the primary boundary: duplicate terminal events stayed zero, parse failures remained explicit, and accounting behavior stayed observable under load.

See the [blocking/non-blocking investigation](docs/investigations/v1.9.2-blocking-vs-nonblocking-runtime.md) for detailed evidence.

## [v1.9.1] - File Descriptor Lifecycle Management

The historical heading is retained, but the existing `v1.9.1` tag points to
`3eebded` (topology-demo expansion), before the FD work in `c4c144d` through
`acb2e37`. The FD changes below describe the intervening development before
v1.9.2, not the contents of that tag.

### Added
- Added the five-port synthetic `send-packet:topology-demo` scenario and packet/lifecycle completion logging at the tagged topology-demo commit.
- Added a move-only `FileDescriptor` ownership model for POSIX file descriptors used by runtime I/O paths.
- Added `FdRegistry` as the runtime descriptor inventory for tracking descriptor state and descriptor type.
- Added runtime-visible descriptor states for active, closed, and released descriptors.
- Added descriptor type tracking for UDP sockets and UNIX control sockets.
- Added `fd-status` and `fd-status:json` control-plane commands for descriptor lifecycle inspection.
- Added shutdown-time FD leak detection so descriptor ownership failures are reported during deterministic teardown.

### Changed
- Integrated UDP socket ownership with the RAII descriptor model, making ingress socket lifetime explicit in runtime state.
- Integrated UNIX control socket ownership with the same lifecycle model used by packet ingress.
- Extended the control context with descriptor registry access so resource ownership can be inspected without bypassing the existing command-dispatch path.
- Promoted descriptor lifecycle state from an implementation detail to an operational signal available through the control plane.

### Operational Behavior
- `fd-status` exposes a human-readable runtime inventory of tracked descriptors, including descriptor number, state, and type.
- `fd-status:json` exposes the same lifecycle inventory as structured control-plane data for automation and validation.
- During shutdown, tracked descriptors are expected to converge through deterministic teardown. Leaked or still-active descriptors are surfaced as lifecycle violations instead of being silently left to process exit.
- Released descriptors remain distinguishable from closed descriptors, preserving ownership transfer semantics when the runtime intentionally gives up responsibility for an FD.

### Engineering Notes
- This milestone brings Linux runtime semantics into the same explicit ownership model already used for packet lifecycle accounting and runtime shutdown.
- Descriptor state is intentionally runtime-visible because file descriptor leaks, ownership transfers, and teardown ordering are operational correctness concerns.
- The registry is observational infrastructure, not an alternate owner. Ownership remains with `FileDescriptor`; `FdRegistry` records lifecycle state for introspection and shutdown validation.
- UDP and UNIX socket integration verifies that descriptor management applies to real runtime resources, not only isolated unit-test handles.

## [v1.9.0] - Switching Runtime Integration

### Added
- Added the switching domain model: `MacAddress`, `MacTable`, `SwitchPort`, `InterfaceRegistry`, `SwitchForwardingEngine`, `ForwardingDecision`, and `ForwardingEvent`.
- Added deterministic MAC learning and forwarding decision behavior for broadcast, unknown unicast, known unicast, and down-port destinations.
- Added `ForwardingDecisionMade` as an observable runtime event emitted by `PacketProcessor` before `PacketProcessed` when a valid packet carries an ingress port.
- Added synthetic control-plane packet injection through `send-packet:broadcast` and `send-packet:learn`, using the same UNIX socket, dispatch, `MessagingBus`, and packet processor path as normal ingress.
- Added `show:mac-table` control-plane inspection for the forwarding engine's learned MAC table.
- Added deterministic multi-port daemon initialization groundwork through `InterfaceRegistry` and four initial `Up` switch ports.

### Changed
- Promoted switching from an isolated model into the packet runtime path: validated packets with ingress-port metadata now pass through the forwarding engine before their terminal processed event is published.
- Extended `Packet` with source MAC, destination MAC, and optional ingress port metadata so the packet lifecycle can carry switching context without replacing existing payload identity semantics.
- Extended the control context from read-only snapshot/config access to controlled runtime interaction: command handlers can publish synthetic packet ingress and inspect switching state while still entering through `dispatchControlRequest()`.
- Made forwarding decisions observable as first-class events rather than hidden side effects. `ForwardingDecisionMade` is emitted before `PacketProcessed`, preserving a clear decision-before-terminal ordering for runtime diagnostics and tests.
- Added a shared `Switching` build target so daemon and test binaries link the same switching implementation.

### Operational Behavior
- `send-packet:broadcast` injects a synthetic broadcast packet into `MessageType::PacketRx`, causing the normal packet processor to validate, learn the source MAC, compute a flood decision, publish `ForwardingDecisionMade`, and then publish `PacketProcessed`.
- `send-packet:learn` injects a deterministic two-packet sequence that first learns a source MAC on one port, then sends known-unicast traffic toward that learned destination.
- `show:mac-table` exposes learned entries as control-plane text output, including table size, MAC address, port ID, and last-seen tick.
- Broadcast and unknown-unicast flood outputs are deterministic because interface state is stored by ordered port ID.

### Engineering Notes
- This milestone connects the control plane to the data-plane simulation without creating a private shortcut: CLI commands still travel through `CLI -> UNIX socket -> dispatchControlRequest -> dispatchV12 -> command handler -> MessagingBus -> PacketProcessor -> SwitchForwardingEngine`.
- The switching engine remains an in-process decision component. It does not transmit frames, drive a NIC, implement VLAN/STP/ACL behavior, or perform real Ethernet forwarding.
- MAC learning is deterministic and explicit, making it suitable for runtime tests, replay-oriented reasoning, and control-plane inspection.
- Forwarding observability is intentionally event-based. Consumers can subscribe to decisions without coupling to the forwarding engine or packet processor internals.

## [v1.8.9] - Replay Determinism and Outcome Validation

### Added
- Added `ReplayRecord`, `ReplayRecorder`, and `ReplayPlayer` as the replay infrastructure for ordered packet ingress capture and replay.
- Added `ReplayOutcome` and `ReplayOutcomeCollector` for observable terminal history capture across processed and dropped packet outcomes.
- Added lifecycle-keyed deterministic failure replay through `FailureConfig::lifecycle_rules`.
- Added replay outcome equivalence tests that compare original and replayed terminal histories.

### Changed
- Defined the replay stream as ingress-only: replay records store `PacketRx` input, while terminal outcomes are regenerated by the runtime under the same deterministic policy.
- Preserved the identity boundary where `packet.id` remains payload identity and `lifecycle_id` remains runtime-owned execution identity.
- Extended deterministic validation from aggregate `PacketStats` equivalence to terminal observable equivalence.

### Validated
- Verified replay equivalence for ordering, lifecycle ordering, drop attribution, and terminal observable history.
- Verified deterministic terminal event ordering through `ReplayOutcomeCollector` sequence numbers.
- Verified reproducible failure replay under lifecycle-based simulated-loss rules.
- Verified replay convergence across processed packets, validation drops, injected drops, and lifecycle-preserving terminal events.

### Engineering Notes
- Replay correctness is validated in tests by comparing observable terminal histories regenerated from recorded ingress and the deterministic failure policy.
- The ingress-only replay model keeps recorded data narrow and requires the runtime to reproduce its own outcomes during validation.
- Lifecycle-keyed failure rules make fault replay stable even when payload packet IDs are duplicated or externally controlled.
- This release completes the replay-verifiable deterministic runtime contract established by lifecycle-based accounting and deterministic failure injection.

## [v1.8.8] - Deterministic Failure Injection

### Added
- Added `FailureInjector` with config-driven `FailureType`, `enabled`, `every_n_packets`, and `delay_ms` controls.
- Added deterministic count-based injection for reproducible packet failure scheduling.
- Added failure types for `MalformedPacket`, `ValidationError`, `SimulatedLoss`, `ArtificialDelay`, and `ProcessingRejection`.
- Added `PacketProcessor` injection support before queue admission.

### Improved
- Preserved lifecycle identity through injected terminal failures so `PacketStats` accounting remains based on `lifecycle_id`.
- Mapped injected terminal failures onto explicit `PacketDropped` reasons:
  - `MalformedPacket` -> `ParseError`
  - `ValidationError` -> `ValidationError`
  - `SimulatedLoss` -> `SimulatedLoss`
  - `ProcessingRejection` -> `ProcessingError`
- Kept overload separate from injection by continuing to emit `QueueOverflow` only from bounded queue admission.
- Defined `ArtificialDelay` as non-terminal timing perturbation; delayed packets still continue to queue admission and normal terminal accounting.

### Validated
- Expanded `PacketPipeline` coverage for deterministic simulated loss, every-N scheduling, and one-terminal-event lifecycle convergence.
- Added drop-reason mapping coverage for malformed, validation, simulated-loss, and processing-rejection failures.
- Added `ArtificialDelay` coverage verifying that delay does not create drops or terminal events by itself.
- Added queue-pressure coverage where injected loss and `QueueOverflow` coexist without collapsing drop attribution.
- Normalized asynchronous packet tests around bounded eventual convergence instead of immediate timing assumptions.

### Documentation
- Added failure-injection architecture documentation covering deterministic scheduling, terminal semantics, overload interaction, and `PacketStats` accounting.
- Updated runtime flow documentation to include `PacketRx -> FailureInjector -> queue admission / validation -> PacketProcessed or PacketDropped -> PacketStats accounting`.
- Added the v1.8.8 failure matrix for supported failure types, injection points, expected events, and drop reasons.

### Tooling
- Added `.clangd` configuration using the generated `build/compile_commands.json` database.
- Enabled `CMAKE_EXPORT_COMPILE_COMMANDS` for CMake builds.
- Updated VS Code C++ configuration to consume compile commands and project include paths.
- Added `.clang-format` with the repository C++20 formatting baseline.
- Improved macOS clangd flag resolution with target and SDK settings; removed invalid ClangTidy configuration.

## [v1.8.7] - Correctness via Lifecycle-Based Accounting

### Added
- Introduced `lifecycle_id` as the runtime-owned identity for one observed packet lifecycle.
- Added terminal accounting fields for `terminal_events`, `pending_terminal_events`, and lifecycle-scoped `duplicate_events`.
- Propagated lifecycle identity through `PacketRx`, `PacketProcessed`, and all `PacketDropped` outcomes.

### Changed
- Reclassified `packet.id` as payload identity supplied by traffic, not as a runtime accounting key.
- Updated `PacketStats` to enforce lifecycle correctness using runtime-assigned identifiers.
- Defined the original aggregate packet accounting model:
  - `terminal_events == processed_packets + total_drops`
  - `ingress_packets == terminal_events + pending_terminal_events`

### Fixed
- Corrected duplicate-event detection so reused sender packet IDs no longer appear as runtime lifecycle violations.
- Prevented ingress-to-terminal accounting from depending on externally supplied packet metadata.

### Engineering Notes
- This release moves packet observability from counter aggregation to auditable lifecycle accounting.
- The design separates transport payload semantics from runtime ownership, which is required for replay, retry, malformed input, and sender-controlled IDs.
- The result is a stronger correctness boundary for asynchronous packet processing: every lifecycle is either terminal or explicitly pending.
- This establishes a correctness contract independent of transport-level behavior.
- The original `ingress_packets == terminal_events + pending_terminal_events` equation assumed every terminal followed `PacketRx`. v2.0 corrected that assumption for pre-ingress drops by tracking active lifecycle IDs.

## [v1.8.5] - Stabilizing Asynchronous Runtime Semantics

### Added
- Added lifecycle completeness tracking and duplicate-terminal detection for asynchronous packet flows.
- Documented the threading model, including synchronous `MessagingBus` dispatch and explicit async handoff points.
- Added concurrent overload coverage for the packet pipeline.

### Changed
- Replaced polling-oriented packet worker behavior with condition-variable-driven queue wakeups.
- Hardened shutdown sequencing across daemon, UDP receiver, control socket, telemetry export, and packet worker ownership.
- Updated async tests to assert eventual convergence rather than synchronous-era immediate state.

### Fixed
- Removed busy-wait behavior from packet processing.
- Fixed timing-dependent teardown races around control socket and UDP shutdown.
- Stabilized packet lifecycle tests under concurrent overload.

### Engineering Notes
- This milestone makes concurrency semantics explicit instead of accidental.
- The project now distinguishes synchronous in-process event dispatch from queue-backed async execution, which is essential for reasoning about thread affinity and shutdown.
- Correctness under load is validated through lifecycle completion, not by assuming immediate callback completion.

## [v1.8.4] - Explicit Backpressure and Bounded Admission

### Added
- Added a bounded `PacketProcessor` work queue with `MAX_QUEUE_SIZE = 1024`.
- Added a dedicated packet worker thread for asynchronous processing.
- Added `QueueOverflow` as a first-class `PacketDropped` reason.
- Exposed pressure metrics through `packet-stats`, including `ingress_packets`, `processed_packets`, `processing_gap`, and structured drops by reason.

### Changed
- Changed `PacketRx` handling from synchronous processing to admission control.
- Packet ingress now either enqueues accepted work or emits an explicit overload drop.
- Control-plane packet statistics now expose backlog and saturation rather than only completed throughput.

### Fixed
- Eliminated the architectural blind spot where synchronous callbacks hid overload by pacing ingress with processing latency.
- Made queue saturation visible as loss instead of unbounded latency or implicit callback slowdown.

### Engineering Notes
- A queue does not make the system faster; it defines an honest capacity boundary.
- This release separates offered load, admitted work, completed work, and overload loss as distinct operational states.
- `QueueOverflow` is intentionally distinct from parse and validation errors so operators can attribute packet loss to admission pressure instead of malformed input.

## [v1.8.3] - Automation-Ready Control Plane Semantics

### Added
- Standardized control-plane responses as JSON with `status`, `data`, and structured `error` objects.
- Added shared JSON response helpers across control handlers.
- Added JSON-aware CLI parsing and proper process exit codes.
- Added control-plane tests covering JSON response behavior.

### Changed
- Made `:json` the supported output modifier for command arguments.
- Removed legacy framed-response parsing from CLI logic.
- Unified control handler output semantics across status, health, metrics, version, and packet statistics.

### Fixed
- Improved error consistency for unknown commands, invalid requests, malformed versions, and unsupported protocol versions.
- Strengthened configuration parsing validation used by the control layer.

### Engineering Notes
- This release moves the control plane from human-oriented text output to an automation-friendly contract.
- JSON responses make observability output suitable for dashboards, tests, and future tooling.
- The runtime remains read-only from the control plane, preserving deterministic execution while improving inspection fidelity.

## [v1.8.2] - Interpretable Packet Rate Telemetry

### Added
- Added packet and byte rate telemetry for packet statistics.
- Exposed both raw interval rates and EWMA-smoothed rates.
- Added deterministic time control through `snapshotAt(now_ms)` for rate validation without wall-clock dependency.
- Added EWMA validation tests and reset-safety coverage.

### Changed
- Moved rate calculation to a gated update model with a minimum one-second measurement window.
- Introduced EWMA smoothing with `alpha = 0.2` for control-plane readability under bursty traffic.

### Fixed
- Reduced misleading per-snapshot volatility caused by scheduler jitter, burst alignment, and tick-to-arrival phase offset.

### Engineering Notes
- Rates are derivative telemetry; cumulative counters remain the canonical integrity signal.
- Raw rates expose observed interval truth, while EWMA rates provide a stable trend signal for operators.
- The design deliberately trades immediate responsiveness for observability stability and should not be used for real-time control decisions.

## [v1.8.1] - Stage-Aware Packet Pipeline Observability

### Added
- Added `PacketValidator` to separate parsing success from semantic validation.
- Added event-driven `PacketDropped` handling through `MessagingBus`.
- Added detailed packet metrics for parse errors, validation errors, and drop totals.
- Added packet source metadata, including source IP and port.

### Changed
- Split packet size accounting into wire size and payload size.
- Moved packet statistics collection to bus subscribers rather than embedding it in producer logic.
- Standardized packet-pipeline logging for clearer runtime observability.

### Fixed
- Prevented malformed input and validation failures from collapsing into a single undifferentiated failure class.

### Engineering Notes
- This release makes packet-path stage ownership visible through structured events.
- Separating parse, validation, drop, and processing events improves root-cause attribution without violating deterministic execution guarantees.
- Wire-size versus payload-size accounting keeps network-layer and processing-layer metrics distinct.

## [v1.8.0] - Controlled Real Network Ingress

### Added
- Added real UDP packet ingestion through `UdpReceiver` and `recvfrom()`.
- Added configurable UDP ingress port with default port `9000`.
- Added packet parsing, validation, timestamping, formatted logging, and UDP echo response.
- Added graceful lifecycle handling for the UDP receiver.

### Changed
- Integrated real UDP ingress into the same `MessagingBus` packet path used by the synthetic packet pipeline.
- Promoted the runtime from fully synthetic packet simulation to hybrid operation with real network input.

### Fixed
- Hardened packet parser behavior with stricter validation and unit coverage.

### Engineering Notes
- This milestone introduces real I/O without allowing external networking to own runtime timing.
- UDP input enters through a controlled event boundary, preserving the deterministic runtime model while enabling realistic ingress behavior.
- The design keeps hardware and kernel integration deferred while validating network-facing runtime behavior early.

## [v1.7.0] - Synthetic Data Plane as a Runtime Test Surface

### Added
- Added a synthetic packet generator that publishes `PacketRx` events.
- Added `PacketProcessor` and `PacketStats` subscribers for packet processing and metrics accumulation.
- Added `packet-stats` visibility through the control plane.

### Changed
- Extended the runtime from system telemetry simulation into a virtual data-plane model.
- Established the event path `PacketGenerator -> PacketRx -> PacketProcessor -> PacketProcessed -> PacketStats`.

### Engineering Notes
- This release creates a controlled packet-processing surface before real NIC, kernel, or BSP integration exists.
- The virtual pipeline makes packet behavior testable inside the deterministic runtime and prepares the architecture for real ingress in v1.8.

## [v1.6.0] - Isolating Telemetry I/O from Runtime Determinism

### Added
- Added non-blocking telemetry enqueue through `TelemetryExportManager::enqueue()`.
- Added a bounded telemetry export queue with default capacity `512`.
- Added a dedicated export worker thread with condition-variable wakeup and shutdown coordination.
- Added telemetry queue pressure metrics for queue size and dropped samples.

### Changed
- Moved telemetry export off the runtime tick path.
- Applied drop-oldest backpressure so newest telemetry samples are retained when the export queue is saturated.

### Fixed
- Prevented slow exporters from blocking deterministic runtime ticks.
- Capped memory growth in the telemetry path under exporter latency or downstream stalls.

### Engineering Notes
- This release formalizes the runtime/export boundary.
- The design favors deterministic tick execution over lossless telemetry export, which is the correct tradeoff for a runtime simulator.
- Queue pressure is surfaced explicitly so dropped telemetry samples are observable rather than hidden.

## [v1.5.0] - Persistent Telemetry as an Operational Trail

### Added
- Added `FileTelemetryExporter` for persistent telemetry output to `telemetry.log`.
- Added append-mode file output so telemetry survives daemon restarts.
- Added mutex protection around export and teardown paths.
- Added deterministic RAII cleanup with flush and close on destruction.

### Changed
- Integrated file export into `TelemetryExportManager` alongside stdout and in-memory exporters.

### Engineering Notes
- Persistent telemetry provides an inspectable operational trail across daemon restarts without changing runtime state. Buffered append output and destructor flush/close do not establish crash or power-loss durability.
- This release intentionally kept the export path simple; moving export work off the runtime path was deferred to v1.6 once persistence semantics were established.

## [v1.4.0] - Stable Error Semantics for Control Protocols

### Added
- Added explicit control protocol version validation.
- Added stable error codes for malformed requests, unsupported versions, unknown commands, and internal errors.
- Added stable wire encoding for protocol errors.

### Changed
- Enforced backward compatibility for supported protocol `v1.2`.
- Rejected unsupported protocol versions instead of allowing ambiguous command handling.

### Fixed
- Removed ambiguity between malformed requests and unsupported protocol versions.

### Engineering Notes
- This release treats errors as part of the protocol contract rather than incidental strings.
- Stable failure semantics are required before external tooling can safely automate against the control plane.
- The control plane remained read-only to avoid introducing runtime mutation while protocol behavior was being stabilized.

## [v1.3.0] - Metadata-Driven Control Plane Extensibility

### Added
- Added metadata-driven command descriptors through `CommandDescriptor`.
- Added `help`, `help <command>`, and `help:<command>` output generated from dispatch metadata.
- Added unified control handler signatures using `ControlContext` and command arguments.

### Changed
- Centralized command registration in the dispatch table.
- Kept CLI behavior presentation-only while daemon-side dispatch retained command logic.
- Improved header hygiene through forward declarations.

### Engineering Notes
- This milestone makes the control plane extensible without touching socket handling or CLI presentation.
- Dispatch metadata becomes the single source of truth for command names, arguments, descriptions, and fields.
- No protocol change was required, preserving v1.2 compatibility while improving maintainability.

## [v1.2.0] - Protocol Versioning as an Evolution Boundary

### Added
- Added versioned control requests using the `version|command` protocol form.
- Added CLI/control commands for `status`, `health`, `metrics`, and `version`.
- Added structured key-value payloads for control responses.
- Added initial `OK` / `ERR` / `END` response framing.

### Changed
- Introduced a centralized command dispatch layer between socket I/O and command handlers.

### Engineering Notes
- This release gives the control plane an explicit compatibility surface.
- Versioned requests allow protocol behavior to evolve without coupling every change to daemon internals.
- The initial framed response model was sufficient for shell inspection and later replaced by JSON semantics in v1.8.3.

## [v1.1.0] - Out-of-Band Runtime Inspection

### Added
- Added a UNIX domain socket control plane at `/tmp/edgenetswitch.sock`.
- Added a dedicated control thread so inspection does not block the runtime loop.
- Added read-only runtime inspection through the initial `status` command.
- Added live telemetry snapshot retrieval.
- Added graceful coordination between runtime and control threads.

### Changed
- Separated runtime execution, control-plane access, and CLI presentation.

### Engineering Notes
- This release introduces out-of-band observability as a core architectural principle.
- Runtime state can be inspected without allowing the control plane to mutate behavior or pause deterministic execution.
- The dedicated control thread establishes the pattern later used for other isolated I/O paths.

## [v1.0.0] - Deterministic Runtime Foundation

### Added
- Added deterministic tick-driven daemon execution.
- Added thread-safe logging with JSON configuration.
- Added in-process `MessagingBus` pub/sub communication.
- Added JSON configuration loading.
- Added telemetry for uptime and tick count.
- Added heartbeat-based health monitoring.
- Added `SystemStart` and `SystemShutdown` lifecycle events.
- Added Catch2 unit coverage for core runtime components.

### Engineering Notes
- This release establishes the simulator's core contract: deterministic runtime behavior with explicit subsystem boundaries.
- The in-process event bus provides decoupling without introducing distributed-system complexity too early.
- The architecture starts with lifecycle, telemetry, health, and testability before hardware, kernel, or data-plane integration.

## Notes

- This changelog focuses on architectural milestones, system behavior, and engineering tradeoffs rather than commit-level detail.
- Full commit-level history, including intermediate and experimental changes, is maintained in Git.
- Historical version spelling is preserved. Git contains both `v1.7` and `v1.7.0` at different commits in the same packet-pipeline development sequence; this document retains its existing `v1.7.0` entry. No v1.8.6 milestone was established by the audited tags, commit messages, or development documents.
- CLI application-version and control-protocol metadata are independent of these project milestones. This changelog does not redefine or synchronize those fields.
