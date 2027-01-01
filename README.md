# EdgeNetSwitch

![C++20](https://img.shields.io/badge/C%2B%2B-20-blue)
![License](https://img.shields.io/badge/license-MIT-green)
![Version](https://img.shields.io/badge/version-v3.0-orange)
![Platform](https://img.shields.io/badge/platform-Linux-lightgrey)

> EdgeNetSwitch is a C++20 embedded Linux networking platform for testing packet forwarding, service lifecycle and telemetry before physical hardware is available.

**v3.0 — Yocto Layer Integration is complete.** BitBake builds a custom ARM64 Linux image with EdgeNetSwitch installed. When the image boots in QEMU, systemd starts the daemon automatically.

A packet can complete processing even when transmission fails. EdgeNetSwitch exposes ingress, forwarding decisions, processing outcomes and transport counters separately so you can locate the failure from the guest console.

## Build and Deployment

| Goal | Workflow | Start here |
| --- | --- | --- |
| Develop and test the runtime | Build with CMake and run CTest on Linux, directly or in the Ubuntu Dev Container. | [Native Linux development](#native-linux-development) |
| Deploy the application to an existing ARM64 system | Build natively in ARM64 Ubuntu and install the binary, configuration and service on Debian ARM64 under QEMU. | [ARM64/QEMU Quickstart](docs/guides/arm64-qemu-quickstart.md) |
| Build a custom ARM64 image | Use Yocto 6.0 and BitBake to generate the kernel and root filesystem, then boot `qemuarm64` with `runqemu`. | [Yocto/QEMU Quickstart](docs/guides/yocto-qemu-quickstart.md) |

## Architecture Overview

### From Yocto metadata to a running service

The [`meta-edgenetswitch` layer](yocto/meta-edgenetswitch/) supplies two deployment recipes. The [application recipe](yocto/meta-edgenetswitch/recipes-edgenetswitch/edgenetswitch/edgenetswitch_3.0.bb) packages the Release executable, JSON configuration and [systemd unit](yocto/meta-edgenetswitch/recipes-edgenetswitch/edgenetswitch/files/edgenetswitch.service) as an IPK. The [image recipe](yocto/meta-edgenetswitch/recipes-core/images/edgenetswitch-image.bb) extends `core-image-minimal` with that package and `iproute2`.

```mermaid
flowchart TB
    subgraph Build["Yocto 6.0 / BitBake"]
        App["edgenetswitch"] -->|IPK| Image["edgenetswitch-image"]
    end
    subgraph Guest["ARM64 QEMU guest"]
        Kernel["Linux kernel"] -->|mounts| Root["EXT4 root filesystem"]
        Kernel -->|starts| Init["systemd"]
        Init -->|edgenetswitch.service| Daemon["EdgeNetSwitchDaemon"]
        CLI["CLI client"] <-->|UNIX socket| Daemon
        Daemon --> Logs["Telemetry and application logs"]
    end
    Image --> Kernel
    Image --> Root
```

The service runs `/usr/bin/EdgeNetSwitchDaemon` in `/var/lib/edgenetswitch`. A `config` symlink resolves the daemon's relative configuration path to `/etc/edgenetswitch/edgenetswitch.json`. With a command argument, the same executable acts as a CLI client over `/tmp/edgenetswitch.sock`.

### Runtime data flow

The data plane models a learning switch in user space. MAC addresses are fields in a textual UDP payload. The daemon performs no kernel-space Ethernet switching. The control plane uses a separate UNIX socket for inspection and synthetic packet injection.

```mermaid
flowchart LR
    subgraph Inputs["External Inputs"]
        UdpEndpoints["UDP Endpoints"]
    end

    subgraph Coordination["Runtime Coordination"]
        IngressManager["IngressManager"]
        IngressEndpoints["UdpReceiver / UdpReadyHandler"]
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
        RuntimeObservability["PacketStats / HealthMonitor / Telemetry"]
    end

    UdpEndpoints --> IngressEndpoints
    IngressManager -. owns .-> IngressEndpoints
    IngressEndpoints --> Bus
    Bus --> PacketProcessor
    PacketProcessor --> SwitchForwardingEngine
    SwitchForwardingEngine -. decision .-> PacketProcessor
    PacketProcessor --> TransportManager
    TransportManager --> PortBackend
    PortBackend --> UdpPeers
    Bus -. runtime events .-> RuntimeObservability
```

`IngressManager` owns one receiver and readiness handler per endpoint. `PacketProcessor` asks the forwarding engine for a decision, dispatches each selected egress port through `TransportManager` and publishes `ForwardingDecisionMade` before `PacketProcessed`.

## Key Engineering Highlights

- **Deterministic dispatch.** `MessagingBus` invokes subscribers synchronously in registration order. Packet processing and telemetry export each own a bounded queue and worker. Replay tests compare ordered terminal outcomes under deterministic failure injection.
- **Linux I/O.** `epoll` handles UDP and control readiness. Each UDP drain handles at most 256 datagrams. `recvmsg()` exposes kernel timestamps (`SCM_TIMESTAMPNS`), receive queue overflow (`SO_RXQ_OVFL`) and truncation (`MSG_TRUNC`) before parsing.
- **Packet accounting.** UDP and synthetic ingress share a `LifecycleIdGenerator`. A sender can reuse `Packet::id` while the runtime tracks each packet by `lifecycle_id`. Counters distinguish queue overflow, other drops, duplicate terminal events and pending work. Completed ID ranges compress consecutive IDs but can grow with sparse IDs.
- **Switching.** The switch learns source MACs, floods broadcasts and unknown destinations, and forwards known unicasts to active ports. Tests invoke `MacTable::ageOut` explicitly. The daemon does not schedule periodic aging.
- **Observability.** Runtime snapshots distinguish lifecycle state from operational health (`HEALTHY`, `DEGRADED`, `OVERLOADED`, `SHUTTING_DOWN`). They report heartbeat silence, rates, latency and queue pressure. On overflow, telemetry drops the oldest sample and increments its drop counter.
- **Failure recovery.** Regression tests check continued forwarding after a failed transmit, isolation of exporter exceptions and rejection of packets after processor shutdown.
- **Controlled shutdown.** `SIGINT` and `SIGTERM` preserve distinct shutdown reasons. The daemon closes control admission, wakes `epoll` through `eventfd`, joins the I/O thread and stops UDP ingress before draining the packet and telemetry workers. RAII manages descriptor lifetime. `PacketProcessor::stop()` alone does not synchronize all in-flight bus callbacks.

### Transport Layer

`TransportManager` owns per-port backends and attributes attempts to the requested port. `VirtualPortBackend` simulates transmission. `UdpPortBackend` serializes the packet and sends it to the configured IPv4 peer. Results distinguish `Success`, `BackendUnavailable`, `PortDown`, `InvalidPacket` and `SendFailed`.

Forwarding decisions, packet completion and transmission are counted separately. A forwarding decision of `Drop` can still lead to `PacketProcessed`. `PacketDropped` is a separate terminal event. Compare `packet-stats` with `transport-stats` when diagnosing loss.

## Validation and Testing

### v3.0 — ARM64 Yocto image

The [v3.0 validation record](docs/development/v3.0-yocto-integration.md) covers a Yocto 6.0 Wrynose build in an ARM64 Ubuntu 24.04 Dev Container on Apple Silicon macOS.

| Check | Observed result |
| --- | --- |
| Image and boot | BitBake generated the ARM64 kernel and compressed EXT4 root filesystem. QEMU booted Linux `6.18.24-yocto-standard` with systemd. |
| Startup and control | The enabled service started automatically on the first and second boots. The CLI reported `RUNNING` and `HEALTHY`. |
| UDP forwarding | One UDP datagram sent through QEMU port forwarding with a broadcast destination MAC produced one ingress event, one processed packet, one flood decision and one successful backend send. No drops or send failures were reported. Destination-peer receipt was not independently checked. |
| Telemetry | The daemon exported samples to `/var/lib/edgenetswitch/telemetry.log`. |
| Service lifecycle | Two restarts produced new PIDs and restored healthy operation. A controlled stop returned exit status 0, released tracked descriptors and removed the control socket. |
| Incremental build | **5,124 of 5,147 tasks** required no re-execution. The remaining 23 succeeded. This measures task reuse in the existing workspace. Independent bit-for-bit reproducibility remains unverified. |

**Development image only.** The QEMU guest uses passwordless root serial login and runs the service as root. Validation covers simulation, with no production hardening, physical hardware deployment or hard real-time guarantees.

### Native tests and earlier milestones

- **Native Linux** — **22/22 CTest targets passed** at `75fbe05` on ARM64 Ubuntu 24.04 with GCC 13.3.0. Coverage includes queue pressure, shutdown, telemetry recovery, control admission, lifecycle accounting, replay, forwarding and descriptor ownership.
- **v2.5 — Debian ARM64** — The [application deployment](docs/development/v2.5-arm64-qemu-systemd-integration.md) verified a non-root systemd service, native ARM64 compilation and guest-loopback UDP forwarding with independent receivers. Those receiver checks apply to the Debian setup.
- **v2.0 — Runtime maturity** — The [v2.0 validation record](docs/development/v2.0-runtime-maturity.md#final-v20-validation) documents the earlier combined AddressSanitizer and UndefinedBehaviorSanitizer runs.

### OpenEmbedded-Core contribution

Building from a local checkout with `externalsrc` exposed a timestamp discovery failure when Git metadata changed during traversal. OpenEmbedded-Core accepted [`reproducible: exclude .git from youngest-file timestamp discovery`](https://git.openembedded.org/openembedded-core/commit/?id=75cfdaea00fd56d59cc121695e43d20873c12d4a) (`75cfdaea00fd`). The fix skips `.git` directories when deriving `SOURCE_DATE_EPOCH`. The pinned Yocto 6.0 revision still needs the [local patch step](docs/guides/yocto-qemu-quickstart.md#apply-the-oe-core-timestamp-fix-once).

## Native Linux Development

Clone on the host and initialize both submodules for testing.

```bash
git clone https://github.com/togunchan/EdgeNetSwitch.git
cd EdgeNetSwitch
git submodule update --init --recursive
```

On macOS, open the checkout in VS Code and select **Dev Containers: Reopen in Container** using the [Ubuntu configuration](.devcontainer/devcontainer.json). From the repository root on Linux, build and test with a C++20 compiler and CMake 3.21 or newer.

```bash
cmake -S . -B build -DBUILD_TESTING=ON
cmake --build build
ctest --test-dir build --output-on-failure
```

Start the foreground daemon with the supplied [configuration](config/edgenetswitch.json). Stop it with Ctrl+C after the demo.

```bash
./build/EdgeNetSwitchDaemon
```

## Quick Demo (No Hardware Required)

| Logical Port | UDP Ingress | UDP Egress Peer |
| --- | --- | --- |
| Port 1 | `0.0.0.0:9001` | `127.0.0.1:9101` |
| Port 2 | `0.0.0.0:9002` | `127.0.0.1:9102` |

In a second terminal at the repository root on the same Linux system, send a broadcast with OpenBSD Netcat (`netcat-openbsd` on Ubuntu). Leave the daemon running in the first terminal.

```bash
./build/EdgeNetSwitchDaemon status
printf 'id=1;src=00:11:22:33:44:55;dst=ff:ff:ff:ff:ff:ff;payload=Hello EdgeNetSwitch' \
  | nc -u -w 1 127.0.0.1 9001
./build/EdgeNetSwitchDaemon packet-stats:json
./build/EdgeNetSwitchDaemon transport-stats
./build/EdgeNetSwitchDaemon show:mac-table
```

Look for one additional processed packet, flood decision and successful send toward `127.0.0.1:9102`. Repeat the queries if the runtime snapshot has not refreshed yet. The [Debian UDP checks](docs/guides/arm64-qemu-quickstart.md#6-repeat-the-recorded-udp-tests) show how to observe the receiver and exercise known unicast.

Inspect the active listeners, file descriptors and loaded configuration.

```bash
./build/EdgeNetSwitchDaemon ingress-stats:json
./build/EdgeNetSwitchDaemon fd-status:json
./build/EdgeNetSwitchDaemon show-config:json
```

For a synthetic learning sequence, run `./build/EdgeNetSwitchDaemon send-packet:learn`. This publishes through `MessagingBus` and bypasses UDP ingress. The [CLI reference](docs/reference/cli-commands.md) covers command syntax and JSON responses.

For direct access to the control protocol without CLI log prefixes, send a request to the UNIX socket.

```bash
echo "1.2|transport-stats" | nc -U /tmp/edgenetswitch.sock
echo "1.2|transport-stats:json" | nc -U /tmp/edgenetswitch.sock
```

## Documentation

| Document | Purpose |
| --- | --- |
| [Yocto/QEMU Quickstart](docs/guides/yocto-qemu-quickstart.md) | Pinned sources, build configuration, packaging, image generation, QEMU boot, service checks and disk refresh. |
| [v3.0 development notes](docs/development/v3.0-yocto-integration.md) | OE-Core correction, build results, package contents, guest validation and incremental rebuild evidence. |
| [ARM64/QEMU Quickstart](docs/guides/arm64-qemu-quickstart.md) | Environment preparation, native ARM64 build, Debian/QEMU deployment, systemd, CLI, UDP, telemetry, and lifecycle checks. |
| [v2.5 development journal](docs/development/v2.5-arm64-qemu-systemd-integration.md) | ARM64/QEMU/systemd engineering history, recorded validation, and limitations. |
| [CLI reference](docs/reference/cli-commands.md) | Supported commands, syntax, response fields, and control-socket behavior. |
| [v2.0 development record](docs/development/v2.0-runtime-maturity.md) | Lifecycle, telemetry, concurrency, accounting, observability, and graceful-degradation reasoning and validation history. |
| [v2.0 release document](docs/releases/v2.0-runtime-maturity.md) | Runtime contracts, validated capabilities, and known boundaries at v2.0. |
| [Linux container workflow](docs/development/linux-container-workflow.md) | Earlier Docker setup and native Linux development commands. |
| [Runtime flow](docs/runtime/flow.md) | Daemon loop, `MessagingBus`, packet lifecycle, replay hooks, telemetry ticks, and signal-aware shutdown. |
| [Epoll shutdown wakeup flow](docs/system/epoll-shutdown-wakeup-flow.md) | `epoll` / `eventfd` readiness-loop shutdown path. |
| [v1.9.4 signal shutdown investigation](docs/investigations/v1.9.4-signal-runtime-investigation.md) | Signal-safe boundary, `SIGINT` / `SIGTERM` differentiation, and shutdown latency finding. |
| [v1.9.7 kernel packet path visibility](docs/development/1.9.7-kernel-packet-path-visibility.md) | `recvmsg()`, ancillary metadata, kernel timestamps, receive-queue drops, socket buffers, truncation, MTU/fragmentation experiments, and bounded ingress under pressure. |
| [v1.9.8 Linux packet path exploration](docs/development/v1.9.8-linux-packet-path-exploration.md) | AF_PACKET, UDP, TAP/TUN, Linux bridge forwarding, and RSS/RPS/RFS experiments. |
| [Daemon and MessagingBus architecture](docs/architecture/daemon.md) | Daemon design, synchronous event dispatch and subsystem ownership. |

## Tech Stack

- C++20, CMake, Catch2 and nlohmann/json
- Linux UDP and UNIX domain sockets, `epoll`, `eventfd`, threads, mutexes, condition variables and atomics
- Yocto 6.0, OpenEmbedded-Core, BitBake, IPK, systemd and QEMU ARM64

## Project Status and Roadmap

The [changelog](CHANGELOG.md) covers the runtime and Debian deployment milestones through v2.5. With v3.0, the application, service and custom image run together in QEMU. The custom kernel modules and device interfaces described in the [architecture overview](docs/architecture/overview.md) remain design goals outside this deployment.

## Contributing

Contributions and technical discussions are welcome. Open an issue to propose an architecture change, share a runtime experiment or report a documentation gap.

## Contact

[![LinkedIn - Murat Toğunçhan Düzgün](https://img.shields.io/badge/LinkedIn-Murat%20To%C4%9Fun%C3%A7han%20D%C3%BCzg%C3%BCn-blue.svg)](https://www.linkedin.com/in/togunchan/)
[![GitHub - togunchan](https://img.shields.io/badge/GitHub-togunchan-black.svg)](https://github.com/togunchan)
