# EdgeNetSwitch — Daemon & MessagingBus Architecture

The EdgeNetSwitch daemon is the central user-space component of the platform.
It represents the runtime firmware logic of a virtual industrial edge device
and is designed to closely mirror real-world embedded Linux systems.

The daemon runs as a long-lived process managed by systemd in the Debian and
Yocto deployments. It coordinates runtime events through the **MessagingBus**.

This design prioritizes modularity, testability, and long-term maintainability.

---

## Daemon Goals

The primary goals of the EdgeNetSwitch daemon are:

- Act as the central control plane of the virtual edge device  
- Orchestrate all runtime behavior without tight coupling between modules  
- Provide a clean separation between kernel space and user space  
- Enable deterministic, observable, and testable system behavior  
- Reflect real industrial firmware architectures used in production devices  

The daemon is intentionally designed as a **system-level component**, not a
simple application.

---

## Non-Goals

The daemon architecture explicitly does **not** aim to:

- Implement real industrial fieldbus protocols (e.g., PROFINET, EtherCAT)  
- Provide hard real-time guarantees  
- Perform high-throughput data-plane packet forwarding  
- Serve as a general-purpose Linux service framework  
- Replace production-grade switch/router firmware  

These constraints keep the scope focused and realistic for a virtual platform.

---

## Position in the Overall Architecture

The daemon resides entirely in the **User-Space Daemon Layer** and interacts with
other layers as follows:

- Receives and transmits UDP datagrams through Linux sockets
- Processes internal logic using modular subsystems
- Handles CLI requests over a UNIX domain socket and exports telemetry

Running `EdgeNetSwitchDaemon` without arguments starts the daemon. With a
command argument, it connects to the running daemon at `/tmp/edgenetswitch.sock`.
Custom kernel module interfaces remain a future extension.

---

## High-Level Daemon Structure

The daemon is composed of independent subsystems:

- Logger  
- MessagingBus  
- Configuration Manager  
- Switching Decision Engine
- Telemetry Engine  
- Health Monitor  
- CLI / Control Interface  

Runtime packet injection from the control interface is intentionally narrow:
commands publish synthetic `PacketRx` events onto `MessagingBus`, then the
normal packet processor and switching decision path handle validation, MAC
learning, forwarding decision publication, and terminal packet events.

Each subsystem:

- Owns its internal state  
- Avoids direct dependencies on other subsystems  
- Uses `MessagingBus` for runtime events and explicit context objects for
  narrow inspection boundaries

This structure enforces loose coupling and predictable system behavior.

---

## Why MessagingBus Is Mandatory

Direct function calls between subsystems introduce:

- Tight coupling  
- Hidden execution paths  
- Difficult test isolation  
- Fragile long-term evolution  

MessagingBus eliminates these issues by enforcing **event-based communication**.

Subsystems publish messages without knowing who consumes them.
Subscribers react to messages without knowing who produced them.

This pattern is standard in:

- Industrial controllers  
- Network appliances  
- Automotive ECUs  
- Telecom infrastructure  

---

## MessagingBus Responsibilities

MessagingBus is responsible for:

- Message publication (`publish`)  
- Subscriber registration (`subscribe`)  
- Thread-safe message dispatch  
- Fan-out delivery to multiple subscribers  
- Basic routing based on message type  

MessagingBus is **not** responsible for:

- Network transport  
- Serialization or encoding  
- Persistent storage  
- Kernel communication logic  
- Scheduling or prioritization  

Those concerns are handled by dedicated adapters or subsystems.

---

## Message Model

All internal communication is expressed as immutable messages.

Each message contains:

- A `MessageType` identifier  
- A timestamp  
- An optional structured payload  

Once published, a message is never modified.

This immutability simplifies reasoning, testing, and concurrency.

---

## Publish / Subscribe Model

### Publishers

- Any subsystem may publish messages  
- Publishing is synchronous within the current execution context
- Message publication returns only after registered callbacks for that message
  have completed
- Publishers are unaware of subscribers

### Subscribers

- Subsystems register callback functions  
- Multiple subscribers per message type are allowed  
- Callbacks execute on the publisher's thread for that `publish()` call
- Subscribers should avoid hidden blocking unless the caller explicitly owns
  that latency

A single message may trigger:

- Logging  
- Telemetry updates  
- Switching decisions
- Health checks  

in deterministic subscription order within the current execution context.

---

## Threading and Concurrency Model

MessagingBus guarantees:

- Thread-safe `publish` and `subscribe` operations  
- Internal synchronization using standard C++ primitives  
- Synchronous callback execution on the publishing thread
- Deterministic dispatch ordering for a given publication context

Initial implementation uses:

- `std::mutex`  
- `std::lock_guard`  

Asynchronous behavior exists only at explicitly bounded queue handoff points,
such as packet processing admission or telemetry export. Those queues are owned
by the receiving subsystem, not by `MessagingBus`.

Future versions may introduce additional concurrency only where it is
operationally justified:

- Bounded handoff queues with explicit capacity and drop semantics
- Subscriber-side workers owned by specific subsystems
- Priority-aware runtime paths with documented ordering guarantees
- Instrumentation for callback latency and queue pressure

The current design favors clarity and correctness over premature optimization.
It is not intended to evolve into a general-purpose asynchronous broker.

---

## Lifecycle Integration

MessagingBus lifecycle is tied to the daemon lifecycle:

1. Constructed during daemon startup  
2. Subsystems register subscriptions  
3. Runtime message flow begins  
4. Graceful shutdown stops producers and lets owning subsystems terminate
   their bounded workers explicitly

MessagingBus contains no global state and can be instantiated per daemon instance.

---

## Testability

MessagingBus is designed to be:

- Unit-testable in complete isolation  
- Independent of OS-specific mechanisms  
- Runnable without QEMU or Yocto  

This allows fast feedback cycles and reliable CI integration.

---

## Future Extensions

MessagingBus serves as a stable core for future extensions:

- Kernel ↔ userspace adapters (netlink-based)  
- CLI command routing  
- Telemetry streaming  
- Fault injection mechanisms  
- Synthetic packet injection and forwarding observability

The core bus remains unchanged while adapters evolve around it.
New adapters must preserve deterministic ownership, explicit concurrency
boundaries, and observable lifecycle semantics.

---

## Summary

The EdgeNetSwitch daemon uses MessagingBus as its internal backbone to enforce a
clean, event-driven architecture.

This approach:

- Mirrors real industrial embedded Linux devices  
- Enables modular growth without architectural erosion  
- Provides a solid foundation for kernel integration and networking simulation  

The result is a realistic, maintainable, and extensible system-level platform.
