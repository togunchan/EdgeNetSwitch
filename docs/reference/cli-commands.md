# CLI Command Reference

## Overview

`EdgeNetSwitchDaemon` serves two purposes: without arguments it starts the runtime
daemon; with a command argument it acts as a CLI client communicating with the
running daemon through a UNIX domain socket. There is no separate `edgenetctl`
executable target in the current CMake configuration.

- [Starting and Addressing the Daemon](#starting-and-addressing-the-daemon)
- [Command Syntax](#command-syntax)
- [Command Reference](#command-reference)
- [Packet Statistics and Field Semantics](#packet-statistics-and-field-semantics)
- [Responses, Errors, and Socket Access](#responses-errors-and-socket-access)
- [Verification Basis](#verification-basis)

## Starting and Addressing the Daemon

Examples assume Linux and a working directory containing `EdgeNetSwitchDaemon`.
For a repository build, run `cd build` first, or use `./build/EdgeNetSwitchDaemon`
from the repository root instead of `./EdgeNetSwitchDaemon`.

```sh
# Terminal 1: starts the foreground daemon (no arguments).
./EdgeNetSwitchDaemon

# Terminal 2, in the same directory: queries the running daemon.
./EdgeNetSwitchDaemon status
```

Startup searches for `config/edgenetswitch.json` in the current directory and then
its ancestors. The deployed executable therefore needs an accessible configuration
tree. Stop the foreground daemon with Ctrl+C (`SIGINT`); `SIGTERM` also requests
shutdown. There is no start/stop subcommand or daemonize flag.

**Every command below requires a running daemon**, including `help` and `version`.
Any argument selects client mode and connects to `/tmp/edgenetswitch.sock` on the
same machine. There is no CLI socket-path, protocol-version, or config-path option.

## Command Syntax

Use one argument, `COMMAND` or `COMMAND:ARGUMENT`. Names and arguments are case
sensitive. The dispatcher splits at the first `:`; subsequent colons remain in
the argument. An empty suffix, such as `packet-stats:`, equals no argument.

The only space-separated convenience form is `help COMMAND`, translated to
`help:COMMAND`. Other extra words are ignored; for example, `status json` returns
text, and `send-packet broadcast` sends no mode. Even quoting `"show mac-table"`
does not work: spaces are not parsed by the dispatcher. There are no registered
command aliases; `--help` and `--version` are unknown commands.

`show:interfaces` and `network-status` are not implemented commands in this checkout.
For unsupported packet-statistics forms, see [Packet Statistics and Field Semantics](#packet-statistics-and-field-semantics).

## Command Reference

In the tables below, `[:json]` means an optional literal `:json` suffix **without
spaces or brackets**. All other arguments are listed explicitly.

### Runtime Status and Health

| Command argument | Response / effect |
| --- | --- |
| `status[:json]` | `state`, `operational_health`, `uptime_ms`, `tick_count`, `snapshot_version`, `snapshot_timestamp_ms`. |
| `health[:json]` | `alive`, `silence_ms`, `last_heartbeat_ms`. |

```sh
./EdgeNetSwitchDaemon status:json
./EdgeNetSwitchDaemon health
```

See [Snapshot Visibility](#snapshot-visibility) for runtime states, health values, and query timing.

### Runtime Configuration and Metrics

| Command argument | Response / effect |
| --- | --- |
| `show-config[:json]` | Loaded configuration subset: `log.level/file`, `daemon.tick_ms`, `udp.enabled/endpoints`, `rate.alpha/window_ms`. Text repeats `udp.endpoint.switch_port/listen/peer`; JSON endpoints contain `switch_port`, `listen` and `peer` (`ip`, `port`). |
| `metrics[:json]` | `uptime_ms`, `tick_count` only. |

```sh
./EdgeNetSwitchDaemon show-config:json
./EdgeNetSwitchDaemon metrics:json
```

### Packet and Forwarding Statistics

| Command argument | Response / effect |
| --- | --- |
| `packet-stats[:json]` | Packet pipeline counters; [field semantics below](#packet-statistics-and-field-semantics). |
| `show:mac-table` | Text `mac_table_size`, followed by `<MAC> port=<id> last_seen=<tick>` per entry. No JSON variant. |
| `transport-stats[:json]` | `tx_packets`, `tx_bytes`, `tx_failed`, `backend_unavailable`, `port_down`, `invalid_packet`. |

```sh
./EdgeNetSwitchDaemon show:mac-table
./EdgeNetSwitchDaemon transport-stats:json
```

### Descriptor and Ingress Inspection

| Command argument | Response / effect |
| --- | --- |
| `fd-status[:json]` | Text `fd_count` and rows with `fd`, `state`, `type`; JSON `fds` array with those row fields. States: `active`, `closed`, `released`, fallback `invalid`; types: `udp_socket`, `unix_socket`, fallback `unknown`. |
| `ingress-stats[:json]` | Text `ingress_socket_count` and rows with `switch_port`, `listen_port`, `fd`, `receive_buffer_bytes`; JSON `ingress_sockets` array with those row fields. |

```sh
./EdgeNetSwitchDaemon fd-status:json
./EdgeNetSwitchDaemon ingress-stats:json
```

### Help and Version Metadata

| Command argument | Response / effect |
| --- | --- |
| `help` | Text command listing; order is unspecified. |
| `help:json` | JSON `commands` object, keyed by command name, each with `description` and `fields`. Also available as `help json`. |
| `help:COMMAND` | Text `command`, `description`, and `fields` list for any of the 12 base command names in this reference. Also `help COMMAND`; subcommands such as `show:mac-table` are not help targets. |
| `version[:json]` | Currently hardcoded `version=1.2.0`, `protocol=1.2`, `build=debug`; not a detected release/build type. |

```sh
./EdgeNetSwitchDaemon help
./EdgeNetSwitchDaemon help packet-stats
./EdgeNetSwitchDaemon help:json
./EdgeNetSwitchDaemon version
```

The reported version, protocol, and build strings are hardcoded metadata,
independent of the project's v2.5 development milestone and CMake build type.

### Synthetic Packet Injection

| Command argument | Response / effect |
| --- | --- |
| `send-packet:broadcast` | Injects one synthetic `PacketRx` on port 2, source `00:11:22:33:44:55`, broadcast destination. JSON data: `result="packet injected"`, `mode="broadcast"`, fresh `lifecycle_id`. |
| `send-packet:learn` | Injects two packets: AA source/broadcast on port 1, then BB source/AA destination on port 2. JSON data: `result="mac learning sequence injected"`. |
| `send-packet:topology-demo` | Injects five packets on ports 1–5: AA/broadcast, BB/AA, CC/AA, DD/EE, EE/CC (source/destination). JSON data: `result="topology demo injected"`, `ports=[1,2,3,4,5]`, `packet_count=5`. |

AA through EE above mean six repeated octets, e.g. `AA:AA:AA:AA:AA:AA`.
Injection commands always return JSON; do not append `:json`. They bypass UDP
ingress, publish through the messaging bus, and can affect learning, counters
and configured UDP egress.
Success acknowledges injection, not processing completion or delivery. The current
daemon registers only switch ports 1 and 2, so the five-port demo does not configure
a five-port topology.

```sh
./EdgeNetSwitchDaemon send-packet:broadcast
./EdgeNetSwitchDaemon send-packet:learn
./EdgeNetSwitchDaemon send-packet:topology-demo
```

## Packet Statistics and Field Semantics

With a daemon already running, execute:

```sh
./EdgeNetSwitchDaemon packet-stats
./EdgeNetSwitchDaemon packet-stats:json
```

`show packet-stats` is not supported. The CLI sends only `show`, ignoring the
second word, and receives `invalid_request` / `unsupported packet mode: `.
`show:packet-stats` is also unsupported; packet statistics are a top-level command.

Both formats expose the following keys unless an exception is stated.

### Identity and Lifecycle Accounting

`Packet::id` is sender-visible packet identity and may repeat. Lifecycle
accounting uses runtime-owned `lifecycle_id`; UDP ingress and synthetic control
injection share its generator.

| Field | Meaning |
| --- | --- |
| `ingress_packets` | Count of `PacketRx` events. |
| `rx_packets`, `processed_packets` | Successfully processed packet lifecycles; both increase on a first `PacketProcessed` terminal event. |
| `rx_bytes` | Payload bytes of successfully processed packets. |
| `terminal_events` | First processed or dropped terminal outcome per lifecycle, including drops before `PacketRx`. |
| `duplicate_events` | Repeated terminal events for an already completed lifecycle; these do not increase outcome counters again. |
| `pending_terminal_events` | Number of active lifecycle IDs still awaiting a first terminal outcome. |
| `processing_gap` | `max(ingress_packets - processed_packets, 0)`, not the pending-lifecycle count. |

Pre-parse UDP drops can increase drop counters without increasing
`ingress_packets`, `rx_packets`, or `rx_bytes`. Terminal-only drops do not cancel
another active lifecycle, and a terminal observed before its `PacketRx` callback
does not reactivate that completed lifecycle.

### Drops and Measurement Fields

- Drops: text `drops_<reason>` and `drops_total`; JSON `drops` object keyed by
  reason, **without** `drops_total`. Reasons are `parse_error`, `validation_error`,
  `queue_overflow`, `rate_limited`, `datagram_truncated`, `simulated_loss`,
  `processing_error`, `internal_error`, `unknown`. Only present reasons are emitted;
  JSON may contain `"drops": {}`. Sum its values for a total.
- Rates: `rx_packets_per_sec`, `rx_bytes_per_sec`, `rx_packets_per_sec_raw`,
  `rx_bytes_per_sec_raw` (smoothed and raw rates respectively).
- Processing latency: `average_processing_latency_ns`, `max_processing_latency_ns`;
  `latency_samples` is **JSON only**.
- UDP observations: `udp_drain_completions`, `last_kernel_receive_realtime_ns`,
  `last_kernel_receive_drop_count`, `last_kernel_to_userspace_receive_latency_ns`.
- Queue: `queue_depth`, `queue_capacity`, `queue_high_water_mark`.

Processing latency covers successful `PacketProcessed` events with an eligible
nonzero monotonic ingress timestamp; dropped paths are not latency samples.
Queue depth counts waiting packets, excluding the packet in flight; the high-water
mark remains after drain.

### Forwarding and Transport Semantics

Switching-decision fields are `forwarding_drop_decisions`,
`forwarding_flood_decisions`, and `forwarding_forward_decisions`.
`ForwardingAction::Drop` is a switching decision, distinct from `PacketDropped`;
a lifecycle can still finish with `PacketProcessed` after a forwarding drop or
transport failure.

Use `transport-stats` for egress attempts: `tx_packets` and `tx_bytes` count
successful backend transmissions; `tx_failed` counts failed attempts, with
`backend_unavailable`, `port_down`, and `invalid_packet` providing categories.
These counters do not independently establish receiver delivery.

### Snapshot Visibility

`status`, `health`, `metrics` and `packet-stats` read the latest published runtime
snapshot, refreshed by the daemon loop; a query immediately after injection may
precede processing or snapshot refresh. Runtime state values are `BOOTING`,
`RUNNING`, `STOPPING`; operational health values are `HEALTHY`, `DEGRADED`,
`OVERLOADED`, `SHUTTING_DOWN`.

## Responses, Errors, and Socket Access

### Formats and Exit Status

Default inspection responses are text; `:json` responses use
`{"status":"ok","data":{...}}`. Errors use
`{"status":"error","error":{"code":"...","message":"..."}}`.
The CLI prints a title, separator and payload through the logger to **stdout**,
including errors. Consequently, CLI JSON output includes log prefixes and is not
a bare JSON document. Exit status is `0` for successful responses and `1` for
JSON errors, socket creation/connect failures, or an empty response. A non-JSON,
nonempty response is treated as success; health values themselves do not set the
exit status.

### Server-Side Errors

| Condition | Error code / message |
| --- | --- |
| Unsupported argument on a text/JSON inspection command | `invalid_request` / `unsupported argument: <arg>` |
| Missing/unsupported mode on `show` or `send-packet` | `invalid_request` / `unsupported packet mode: <arg>` (including an empty argument) |
| Unknown command or unknown help target | `unknown_command` / `unknown command: <name>` |
| Required snapshot or handler dependency unavailable | `internal_error`; e.g. `runtime snapshot not available`, `config is not available`, `forwarding engine unavailable`, `fd registry unavailable`, `transport manager unavailable`, `ingress manager unavailable`, `lifecycle generator unavailable`, `messaging bus unavailable` |
| No `\|` separator in a raw socket request | `invalid_request` / `malformed_request` |
| Empty version or command | `invalid_request` / `missing version or command` |
| Version not in single-digit `N.N` format | `invalid_version_format` / `invalid protocol version format: <version>` |
| Well-formed version other than `1.2` | `unsupported_version` / `unsupported protocol version: <version>` |

### Local CLI Errors

No daemon/socket access produces `CLI: connect() failed (is daemon running?)`;
an empty reply produces `CLI: no response from daemon`. These are local log
messages, not server JSON errors.

### Raw Socket Access and Limits

To obtain the payload without CLI logging, send `1.2|COMMAND[:ARGUMENT]` directly
over the UNIX stream socket (requires `nc` with UNIX socket support):

```sh
printf '1.2|packet-stats:json' | nc -U /tmp/edgenetswitch.sock
```

The server trims trailing whitespace from the command, handles one request per
connection and closes it after its response. Its single nonblocking read can also
close a connection without a response if request data is not yet readable.
Current handlers supply the payload directly, without an `OK`/`ERR`/`END` wrapper.
The server performs one read of at most 127 bytes; keep requests short and send
each complete request together.

## Verification Basis

### Source Inspection

Checked against repository commit `c44a320` on 2026-11-28:
[CLI/startup](../../src/daemon/main.cpp),
[dispatcher and all handlers](../../src/control/ControlDispatch.cpp),
[socket server](../../src/control/ControlServer.cpp),
[JSON envelopes](../../src/control/JsonResponse.hpp),
[protocol validation](../../include/edgenetswitch/control/ControlProtocol.hpp),
[configuration lookup](../../src/core/Config.cpp),
[packet accounting](../../src/packet/PacketStats.cpp),
[control tests](../../tests/control_tests.cpp) and [README examples](../../README.md).
Handler implementations determine the fields above: built-in help metadata is
partial and, for example, lists `timeout_ms` although `health` actually returns
`silence_ms` and `last_heartbeat_ms`.

### Recorded Execution Results

The existing record reports successful Linux daemon and `ControlTests` builds,
and passing `ControlTests`. Committed regression coverage is in the
[control tests](../../tests/control_tests.cpp).

It also reports an additional **72 CLI/protocol checks** covering executable
command forms, help conveniences, invalid forms, protocol errors, and
daemon-required behavior against a temporary Linux daemon with UDP disabled;
it shut down cleanly. These were temporary checks performed during documentation
work, separate from committed automated regression tests.

These results validate CLI/control behavior, not external UDP delivery or
ARM64/QEMU deployment. Those are covered by the [Quickstart](../guides/arm64-qemu-quickstart.md)
and [v2.5 journal](../development/v2.5-arm64-qemu-systemd-integration.md).
The recorded builds and execution checks were not rerun for this refinement.
