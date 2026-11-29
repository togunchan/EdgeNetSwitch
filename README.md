# EdgeNetSwitch

![C++20](https://img.shields.io/badge/C%2B%2B-20-blue)
![License](https://img.shields.io/badge/license-MIT-green)
![Version](https://img.shields.io/badge/version-v2.5-orange)
![Platform](https://img.shields.io/badge/platform-Linux-lightgrey)

> Debugging embedded network systems after hardware integration is too late.  
> EdgeNetSwitch is an industrial-style C++20 Linux networking runtime for embedded systems simulation and validation before hardware exists.

## Problem

Embedded networking systems are often debugged too late: after hardware is available, after kernel integration has started, and after concurrency bugs are already mixed with driver, BSP, and timing behavior.

That makes packet loss, shutdown races, observability gaps, and lifecycle accounting errors difficult to reproduce. The core runtime needs to be designed and validated before it is buried under platform-specific complexity.

## Solution

EdgeNetSwitch models a small network runtime in C++20. UDP traffic enters through configured ingress endpoints, packets move through a synchronous event bus and bounded worker handoffs, switching decisions are computed in-process, and runtime state is inspected through a UNIX-socket control plane.

The runtime keeps concurrency, resource ownership, overload behavior, telemetry, replay, failure injection, and shutdown sequencing explicit so they can be tested before hardware or kernel integration hides the failure modes.

The system enables early validation of:

- how packets enter, move through, and complete inside the daemon
- where concurrency, ownership, and bounded handoff boundaries sit
- how overload, descriptor lifecycle, and shutdown behavior are reported
- whether replay, failure-injection, and switching scenarios produce expected outcomes
- what telemetry and control-plane views expose while the runtime is active

## Key Engineering Highlights

- C++20 runtime ownership: RAII descriptors, explicit worker shutdown, admission closure, controlled drain/join, and a lost-wakeup-safe condition-variable protocol.
- Multi-endpoint UDP ingress: `IngressManager` owns endpoints mapping logical ports to independent listen/peer addresses; readiness dispatch drains at most 256 datagrams.
- Linux receive observability: `recvmsg()`, `SO_TIMESTAMPNS` / `SCM_TIMESTAMPNS`, `SO_RXQ_OVFL`, receive timing, and socket-buffer snapshots; `MSG_TRUNC` becomes `DatagramTruncated` before parsing.
- Explicit concurrency boundaries: synchronous `MessagingBus` callbacks and bounded packet admission with classified `QueueOverflow` drops.
- Bounded asynchronous telemetry: drop-oldest eviction, `dropped_count`, per-exporter exception isolation, and deterministic shutdown drain.
- Lifecycle identity and accounting: shared `LifecycleIdGenerator` for UDP/control traffic, separate `Packet::id` and `lifecycle_id`, active lifecycle tracking, duplicate terminal detection, and completed-range compression.
- Replay and deterministic failure injection: recorded outcomes, loss, delay, and rejection scenarios can be reproduced and checked.
- Learning-switch forwarding: MAC learning, aging, flooding, and known-unicast decisions feed `TransportManager` and `PortBackend`; `ForwardingDecisionMade` precedes terminal processing.
- Operational visibility: packet queue depth/capacity/high-water mark, rates, latency, distinct drop reasons, forwarding counters, requested-port egress attribution, and heartbeat silence.
- Operational health: `Healthy`, `Degraded`, `Overloaded`, and `ShuttingDown` describe operating condition separately from lifecycle `RuntimeState`.
- Graceful degradation: regressions verify continued processing after localized packet/transport failures, exporter-worker survival, and rejected post-stop processor admission.
- Linux readiness and shutdown: `epoll` handles UDP/control I/O, `eventfd` wakes shutdown, stop-before-run is safe, and `SIGINT` / `SIGTERM` retain distinct shutdown reasons.
- UNIX-domain control plane: synchronized snapshots, config, health, packet/descriptor/MAC-table state, and deterministic packet injection.

Completed ranges compress the normal monotonic lifecycle model; arbitrary indefinitely sparse IDs can still grow retained ranges. Teardown quiesces ingress/control producers before `PacketProcessor::stop()`, which is not a global callback synchronization barrier.

## v2.0 — Runtime Maturity

v2.0 matures the existing packet architecture through deterministic lifecycle/shutdown, safe concurrency boundaries, bounded asynchronous telemetry, correct lifecycle accounting, operational visibility/health, and graceful-degradation and recovery validation. The development record and release document linked below describe its engineering history and runtime contracts.

## v2.5 — ARM64 / QEMU / systemd Integration

v2.5 completes the recorded deployment validation on **Debian ARM64 under QEMU**, using HVF acceleration on an Apple Silicon macOS host. The Release executable was **compiled natively in an ARM64 Ubuntu Linux development container**, not cross-compiled from another architecture.

Validated in this environment:

- systemd service integration, automatic startup after guest reboot, manual service restart, and UNIX-domain control queries reporting `RUNNING` / `HEALTHY`.
- Real Linux UDP ingress and egress over guest loopback, broadcast flooding, MAC learning, and known-unicast forwarding to independent UDP receivers.
- Persistent file telemetry after correcting log-file ownership, with new samples present after controlled shutdown; `SIGTERM` handling, worker shutdown, and socket cleanup.

These results cover the recorded experiments, not a complete clean-machine run of the Quickstart. Custom Yocto images and BitBake integration remain future v3.0 work. The Quickstart and development journal below separate deployment instructions from experimental evidence and its limits.

## Architecture Overview

```mermaid
flowchart LR
    subgraph Inputs["External Inputs"]
        UdpEndpoints["UDP Endpoints"]
    end

    subgraph Coordination["Runtime Coordination"]
        IngressManager["IngressManager"]
        IngressEndpoints["UdpReceiver / UdpReadyHandler endpoints"]
        Bus["MessagingBus"]
    end

    subgraph Processing["Processing"]
        PacketProcessor["PacketProcessor"]
        SwitchForwardingEngine["SwitchForwardingEngine"]
        TransportManager["TransportManager"]
    end

    subgraph Network["Network I/O"]
        PortBackend["PortBackend"]
        UdpPeers["UDP Peers"]
    end

    subgraph Observability["Observability"]
        RuntimeObservability["Runtime Observability"]
    end

    UdpEndpoints --> IngressEndpoints
    IngressManager -. owns .-> IngressEndpoints
    IngressEndpoints --> Bus
    Bus --> PacketProcessor
    PacketProcessor --> SwitchForwardingEngine
    SwitchForwardingEngine --> TransportManager
    TransportManager --> PortBackend
    PortBackend --> UdpPeers
    Bus -. runtime events .-> RuntimeObservability
```

`IngressManager` owns one `UdpReceiver` / `UdpReadyHandler` pair per configured endpoint. Runtime Observability combines `PacketStats`, `HealthMonitor`, and asynchronous `TelemetryExportManager` exports. Detailed component and lifecycle contracts are in [docs/](docs/).

## Transport Layer

The transport layer connects switching decisions to outbound packet I/O.

`PortBackend` returns a `TransmitResult` with status `Success`, `BackendUnavailable`, `PortDown`, `InvalidPacket`, or `SendFailed`. `VirtualPortBackend` simulates transmission; `UdpPortBackend` serializes packets into the textual UDP format and sends them to configured IPv4 peers using an RAII `FileDescriptor`, optionally tracked in `FdRegistry`.

`TransportManager` owns registered backends and is authoritative for requested egress-port attribution, including when a backend returns an incorrect port ID. Transport counters expose successful packets/bytes, failed attempts, unavailable backends, down ports, and invalid packets through synchronized value snapshots.

Transport failure does not automatically generate `PacketDropped`; the lifecycle can still complete with `PacketProcessed`. Likewise, `ForwardingAction::Drop != PacketDropped`: forwarding decisions and terminal lifecycle outcomes are counted separately.

```bash
echo "1.2|transport-stats" | nc -U /tmp/edgenetswitch.sock
echo "1.2|transport-stats:json" | nc -U /tmp/edgenetswitch.sock
```

## Documentation

| Document | Purpose |
| --- | --- |
| [ARM64/QEMU Quickstart](docs/guides/arm64-qemu-quickstart.md) | Environment preparation, native ARM64 build, Debian/QEMU deployment, systemd, CLI, UDP, telemetry, and lifecycle checks. |
| [v2.5 development journal](docs/development/v2.5-arm64-qemu-systemd-integration.md) | ARM64/QEMU/systemd engineering history, recorded validation, and limitations. |
| [CLI reference](docs/reference/cli-commands.md) | Supported commands, syntax, response fields, and control-socket behavior. |
| [v2.0 development record](docs/development/v2.0-runtime-maturity.md) | Lifecycle, telemetry, concurrency, accounting, observability, and graceful-degradation reasoning and validation history. |
| [v2.0 release document](docs/releases/v2.0-runtime-maturity.md) | Runtime contracts, validated capabilities, and known boundaries at v2.0. |
| [Runtime flow](docs/runtime/flow.md) | Daemon loop, `MessagingBus`, packet lifecycle, replay hooks, telemetry ticks, and signal-aware shutdown. |
| [Epoll shutdown wakeup flow](docs/system/epoll-shutdown-wakeup-flow.md) | `epoll` / `eventfd` readiness-loop shutdown path. |
| [v1.9.4 signal shutdown investigation](docs/investigations/v1.9.4-signal-runtime-investigation.md) | Signal-safe boundary, `SIGINT` / `SIGTERM` differentiation, and shutdown latency finding. |
| [v1.9.7 kernel packet path visibility](docs/development/1.9.7-kernel-packet-path-visibility.md) | `recvmsg()`, ancillary metadata, kernel timestamps, receive-queue drops, socket buffers, truncation, MTU/fragmentation experiments, and bounded ingress under pressure. |
| [v1.9.8 Linux packet path exploration](docs/development/v1.9.8-linux-packet-path-exploration.md) | AF_PACKET, UDP, TAP/TUN, Linux bridge forwarding, and RSS/RPS/RFS experiments. |
| [Daemon and MessagingBus architecture](docs/architecture/daemon.md) | Daemon composition, event dispatch, and control-plane integration. |

## Tech Stack

- C++20, CMake >= 3.21
- Catch2 for unit coverage
- nlohmann/json for configuration and control responses
- POSIX UDP sockets and UNIX domain sockets
- Linux `epoll` and `eventfd`
- `std::thread`, `std::mutex`, `std::condition_variable`, atomics
- Linux runtime; macOS host for editing, container development, and QEMU

## Changelog

See [CHANGELOG.md](CHANGELOG.md) for the architectural milestone history and release-level engineering notes.

## Current Status

**v2.0 runtime maturity and v2.5 Debian ARM64/QEMU deployment validation are complete.** The runtime provides UDP-based switching simulation, bounded packet/telemetry queues, operational visibility/health, replay, and failure-injection coverage.

Next: **v3.0 — Yocto integration and complete embedded Linux simulation**, including custom image generation and BitBake packaging. The current Debian deployment is the application-integration milestone.

## Intended Audience

This project is designed for engineers working on:

- embedded systems
- network runtimes
- event-driven architectures
- deterministic systems and observability

## Getting Started

### Development environment

Build and test on Linux. On macOS, use the Ubuntu [Dev Container configuration](.devcontainer/devcontainer.json) with VS Code's **Dev Containers: Reopen in Container** command. The existing [Linux container workflow](docs/development/linux-container-workflow.md) explains dependencies, build, and test commands; it records the earlier Docker workflow.

Clone on the host, then run the remaining commands from the repository root in Linux or the development container:

```bash
git clone https://github.com/togunchan/EdgeNetSwitch.git
cd EdgeNetSwitch
git submodule update --init --recursive
```

Build and verify (C++20 compiler and CMake >= 3.21):

```bash
cmake -S . -B build -DBUILD_TESTING=ON
cmake --build build
ctest --test-dir build --output-on-failure
```

Run the foreground daemon using the supplied `config/edgenetswitch.json`:

```bash
./build/EdgeNetSwitchDaemon
```

Stop with Ctrl+C (`SIGINT`); `SIGTERM` also requests controlled shutdown. In another terminal, the same executable accepts CLI commands through `/tmp/edgenetswitch.sock`; there is no separate `edgenetctl` target.

The [final v2.0 validation record](docs/development/v2.0-runtime-maturity.md#final-v20-validation) reports **22/22** passing Linux CTest targets, including **22/22** under AddressSanitizer + UndefinedBehaviorSanitizer with `ASAN_OPTIONS=detect_leaks=1` and `UBSAN_OPTIONS=print_stacktrace=1`. These are recorded v2.0 results, not a new v2.5 test run.

Coverage includes lifecycle/drain, telemetry recovery, control admission, accounting, queue pressure, health, replay, MAC learning/aging, multi-endpoint forwarding, descriptor ownership, and `epoll` / `eventfd`. These results validate the executed regressions, not every possible concurrency interleaving.

### ARM64/QEMU deployment

Follow the [ARM64/QEMU Quickstart](docs/guides/arm64-qemu-quickstart.md) for Apple Silicon host preparation, the native ARM64 Release build, Debian guest setup, deployment, systemd installation, and runtime validation.

## Quick Demo (No Hardware Required)

With the daemon running on Linux, the supplied [runtime configuration](config/edgenetswitch.json) maps two logical ports:

| Logical Port | UDP Ingress | UDP Egress Peer |
| --- | --- | --- |
| Port 1 | `0.0.0.0:9001` | `127.0.0.1:9101` |
| Port 2 | `0.0.0.0:9002` | `127.0.0.1:9102` |

From another terminal on the same Linux system, query status and inject one broadcast using Netcat. These examples use the repository build; in the deployed QEMU guest, substitute `/opt/edgenetswitch/EdgeNetSwitchDaemon` for `./build/EdgeNetSwitchDaemon`:

```bash
./build/EdgeNetSwitchDaemon status
printf 'id=1;src=00:11:22:33:44:55;dst=ff:ff:ff:ff:ff:ff;payload=Hello EdgeNetSwitch' \
  | nc -u -w 1 127.0.0.1 9001
./build/EdgeNetSwitchDaemon packet-stats:json
./build/EdgeNetSwitchDaemon show:mac-table
```

The MAC addresses are fields in EdgeNetSwitch's textual UDP packet format. Port 1's broadcast is flooded to port 2's UDP peer at `127.0.0.1:9102`; this models switching decisions in user space rather than switching raw Ethernet frames. Counters are published asynchronously, so an immediate query may precede processing or snapshot refresh. The Quickstart's UDP validation section shows receiver setup and known-unicast checks.

Additional inspection commands:

```bash
./build/EdgeNetSwitchDaemon ingress-stats:json
./build/EdgeNetSwitchDaemon fd-status:json
./build/EdgeNetSwitchDaemon show-config:json
```

For a synthetic learning sequence, use `./build/EdgeNetSwitchDaemon send-packet:learn`. It publishes through `MessagingBus` and exercises MAC learning and forwarding, while bypassing UDP ingress. The CLI reference lists the remaining inspection and injection commands.

## Contributing

This project is primarily a systems architecture exploration.

Contributions, experiments, and technical discussions are welcome.

Open an issue for:

- architecture ideas
- runtime experiments
- documentation improvements

## Contact

[![LinkedIn - Murat Toğunçhan Düzgün](https://img.shields.io/badge/LinkedIn-Murat%20To%C4%9Fun%C3%A7han%20D%C3%BCzg%C3%BCn-blue.svg)](https://www.linkedin.com/in/togunchan/)
[![GitHub - togunchan](https://img.shields.io/badge/GitHub-togunchan-black.svg)](https://github.com/togunchan)
