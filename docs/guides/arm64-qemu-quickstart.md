# EdgeNetSwitch v2.5 — macOS Apple Silicon ARM64/QEMU Workflow

## Scope and verification basis

This guide follows the [v2.5 development notes](../development/v2.5-arm64-qemu-systemd-integration.md): **Apple Silicon macOS → QEMU Debian ARM64**, with a native ARM64 Ubuntu build through VS Code Dev Containers. Windows and Intel Mac hosts are outside its scope.

- **Recorded:** Debian boot, SSH, native build, manual deployment, CLI, UDP forwarding, systemd lifecycle and telemetry output after ownership correction.
- **Documented setup:** prerequisite installation, repeatable file transfer, initial log preparation and additional inspection commands below are supported by repository configuration or linked tool references. They extend the recorded workflow; they are not additional historical test results.
- **Still unverified:** following the complete guide on a clean second computer. Static documentation checks do not establish end-to-end reproducibility.

The recorded host was an M3 Pro MacBook Pro with QEMU 10.1.3/HVF; the guest was Debian 13.8 ARM64 with systemd. Build tools were GCC 13.3.0 and CMake 3.28.3. New installations may obtain newer versions; the commands do not pin all tooling.

## 1. Required environment

### macOS tools and firmware — documented setup

Use an Apple Silicon Mac running a macOS release supported by Homebrew and Docker Desktop, with space for the container, ISO and growing 16 GiB virtual disk. Docker Desktop requires at least 4 GB of host RAM; QEMU below assigns 1 GiB to the guest.

Install [Homebrew](https://brew.sh/) using its official installer and follow its printed PATH setup instructions. Then, in a **macOS terminal**:

```bash
brew install qemu git
uname -sm
qemu-system-aarch64 --version
qemu-system-aarch64 -accel help
ls -lh /opt/homebrew/share/qemu/edk2-aarch64-code.fd
ls -lh /opt/homebrew/share/qemu/edk2-arm-vars.fd
command -v ssh scp curl shasum
```

Expect `Darwin arm64`, HVF support and both firmware files. The [Homebrew QEMU package](https://formulae.brew.sh/formula/qemu) supplies QEMU; verify its installed firmware rather than assuming another version has identical filenames. The launch commands retain the experiment's `/opt/homebrew` paths. If either file is absent, resolve the package/version difference before launching; do not substitute an arbitrary variable-store image. The writable variables copy in section 2 must remain separate from the read-only code image.

### Repository and VS Code container — documented setup

Install and start [Docker Desktop for Apple Silicon](https://docs.docker.com/desktop/setup/install/mac-install/). Install [VS Code and the Dev Containers extension](https://code.visualstudio.com/docs/devcontainers/containers). On **macOS**, clone as described in the [README](../../README.md):

```bash
git clone --recurse-submodules https://github.com/togunchan/EdgeNetSwitch.git
cd EdgeNetSwitch
git submodule update --init --recursive
docker info
```

For an existing checkout, enter that checkout and run the submodule command instead of cloning again. Open this repository folder in VS Code, then run **Dev Containers: Reopen in Container** from the Command Palette. Wait for container creation and its package installation to complete.

The existing [devcontainer configuration](../../.devcontainer/devcontainer.json) uses `ubuntu:24.04` and installs `build-essential`, `cmake`, `git`, `clangd` and `gdb`. It retains the repository's `NET_ADMIN`/`SYS_ADMIN` capabilities. No alternate Docker launch workflow is needed. The project requires C++20 and CMake >= 3.21; it does not declare an exact minimum GCC version. The v2.5 build required both submodules. With v3.0 CMake rules, `BUILD_TESTING=OFF` skips Catch2. The nlohmann_json submodule is still required.

**VS Code container terminal — documented setup for the ELF inspection utility:**

```bash
apt-get update
apt-get install -y file
```

The configured container uses root by default. If your existing container uses another account, use its administrative access for package installation. Build in the container, not the macOS terminal. [Section 3](#3-build-and-transfer-the-executable) checks the architecture before compiling.

## 2. Prepare and boot the Debian guest

Skip disk/installer preparation for an existing VM. Preserve its disk and writable UEFI variables.

**macOS — first installation, recorded command forms:**

```bash
mkdir -p ~/VMs/EdgeNetSwitch
cd ~/VMs/EdgeNetSwitch
curl -fL --retry 3 -O \
  https://cloudfront.debian.net/debian-cd/current/arm64/iso-cd/debian-13.8.0-arm64-netinst.iso
curl -fL -O \
  https://cloudfront.debian.net/debian-cd/current/arm64/iso-cd/SHA256SUMS
grep -E '^[[:xdigit:]]{64}  debian-13\.8\.0-arm64-netinst\.iso$' SHA256SUMS | shasum -a 256 -c -
test ! -e edgenetswitch-arm64.qcow2 && \
  qemu-img create -f qcow2 edgenetswitch-arm64.qcow2 16G
cp -n /opt/homebrew/share/qemu/edk2-arm-vars.fd ./edk2-arm-vars.fd
```

The checksum must report `debian-13.8.0-arm64-netinst.iso: OK`; stop if the exact entry is missing or the check fails. The filename filter above tightens the recorded checksum command. The [official current checksum list](https://cloudfront.debian.net/debian-cd/current/arm64/iso-cd/SHA256SUMS) still listed this image when reviewed on 2026-11-28. A version-specific download endpoint could not be verified during this review, so the recorded URL is retained. `current` can advance: if the pinned image disappears, locate Debian's official archived image and matching checksums before continuing; do not silently switch releases. See [Debian image verification](https://www.debian.org/CD/verify). Signature verification was not performed in the recorded run.

Create the disk only once. `cp -n` preserves an existing writable UEFI variables file; do not reset it during normal starts.

### Installer startup — macOS

```bash
cd ~/VMs/EdgeNetSwitch

qemu-system-aarch64 \
  -machine virt,accel=hvf \
  -cpu host \
  -smp 2 \
  -m 1024 \
  -drive if=pflash,format=raw,readonly=on,file=/opt/homebrew/share/qemu/edk2-aarch64-code.fd \
  -drive if=pflash,format=raw,file=edk2-arm-vars.fd \
  -drive if=virtio,format=qcow2,file=edgenetswitch-arm64.qcow2 \
  -device virtio-scsi-pci \
  -drive if=none,id=cdrom,format=raw,media=cdrom,readonly=on,file=debian-13.8.0-arm64-netinst.iso \
  -device scsi-cd,drive=cdrom,bootindex=1 \
  -netdev user,id=net0 \
  -device virtio-net-pci,netdev=net0 \
  -device ramfb \
  -device qemu-xhci \
  -device usb-kbd \
  -device usb-tablet \
  -display cocoa \
  -serial mon:stdio
```

Select `Install`, use guided partitioning of the whole **virtual** disk, create a normal Debian user and choose `SSH server` plus `standard system utilities` without a desktop environment. The recorded installation left the root password empty and used sudo through the normal account. Full installer choices and boot observations are in the development notes.

After installation finishes, stop that QEMU process before normal startup. If Linux is running, use `sudo poweroff`. The experiment initially returned to the installer because the ISO was still attached; removing it is part of normal startup below.

### Normal startup with SSH forwarding — macOS

```bash
cd ~/VMs/EdgeNetSwitch

qemu-system-aarch64 \
  -machine virt,accel=hvf \
  -cpu host \
  -smp 2 \
  -m 1024 \
  -drive if=pflash,format=raw,readonly=on,file=/opt/homebrew/share/qemu/edk2-aarch64-code.fd \
  -drive if=pflash,format=raw,file=edk2-arm-vars.fd \
  -drive if=virtio,format=qcow2,file=edgenetswitch-arm64.qcow2 \
  -netdev user,id=net0,hostfwd=tcp:127.0.0.1:2222-:22 \
  -device virtio-net-pci,netdev=net0 \
  -device ramfb \
  -device qemu-xhci \
  -device usb-kbd \
  -device usb-tablet \
  -display cocoa \
  -serial mon:stdio
```

Keep QEMU running. If UEFI Shell appears, enter `exit` and select the installed disk in Boot Manager; the recorded label was `UEFI Misc Device`.

**Guest console — normal Debian login, after network access is available:**

The following package preparation completes the fresh-guest prerequisites; it was not recorded as a clean-install test. If DHCP is missing, first use the conditional recovery in [section 8](#8-troubleshooting-and-next-validation).

```bash
sudo apt-get update
sudo apt-get install -y openssh-server iproute2 netcat-openbsd
sudo systemctl enable --now ssh
uname -m
ps -p 1 -o comm=
ip -br addr
ip route
getent hosts deb.debian.org
systemctl is-active ssh
sudo ss -lntp | grep ':22'
```

Expect `aarch64`, PID 1 `systemd`, DHCP/default routing and SSH on TCP 22. If the NIC name differs from `/etc/network/interfaces`, follow the conditional recovery in [section 8](#8-troubleshooting-and-next-validation).

**macOS — another terminal:**

```bash
export ENS_GUEST_USER='your-debian-login'
ssh -p 2222 "${ENS_GUEST_USER}@127.0.0.1"
```

This forwards host loopback TCP 2222 to guest SSH TCP 22. Set the login variable again in a new macOS shell.

## 3. Build and transfer the executable

Use the container opened in section 1. The recorded workspace was `/workspaces/EdgeNetSwitch`; confirm your terminal is at the repository root.

**ARM64 Linux container — repository root:**

```bash
uname -m
g++ -dumpmachine
cmake --version
cmake -S . -B build-arm64-release \
  -DCMAKE_BUILD_TYPE=Release \
  -DBUILD_TESTING=OFF
cmake --build build-arm64-release \
  --target EdgeNetSwitchDaemon --parallel 2
file build-arm64-release/EdgeNetSwitchDaemon
```

Stop if these checks do not show `aarch64`, `aarch64-linux-gnu`, CMake >= 3.21 and an ARM aarch64 Linux ELF respectively; correct the container architecture/tooling before transfer. This is native compilation, not cross-compilation. The recorded Ubuntu-built executable ran on the Debian guest. ARM64 architecture alone does not establish compatibility with another guest's glibc/libstdc++; inspect `ldd ~/EdgeNetSwitchDaemon` in the guest after transfer if the loader or a library is missing.

**macOS — first installation and subsequent updates, corrected transfer procedure:**

Use `docker ps` to identify the VS Code development container. This procedure copies the JSON **file** into a prepared directory, avoiding `config/config` on repeat runs. It follows [Docker's file-copy rules](https://docs.docker.com/reference/cli/docker/container/cp/); it is a documentation correction to the original directory-copy sequence.

```bash
docker ps --format 'table {{.ID}}\t{{.Names}}\t{{.Image}}'
export ENS_CONTAINER='your-container-id-or-name'
export ENS_GUEST_USER='your-debian-login'
mkdir -p ~/VMs/EdgeNetSwitch/config
docker cp "${ENS_CONTAINER}:/workspaces/EdgeNetSwitch/build-arm64-release/EdgeNetSwitchDaemon" \
  ~/VMs/EdgeNetSwitch/EdgeNetSwitchDaemon
docker cp "${ENS_CONTAINER}:/workspaces/EdgeNetSwitch/config/edgenetswitch.json" \
  ~/VMs/EdgeNetSwitch/config/edgenetswitch.json
ssh -p 2222 "${ENS_GUEST_USER}@127.0.0.1" 'mkdir -p ~/config'
scp -P 2222 ~/VMs/EdgeNetSwitch/EdgeNetSwitchDaemon \
  "${ENS_GUEST_USER}@127.0.0.1:~/EdgeNetSwitchDaemon"
scp -P 2222 ~/VMs/EdgeNetSwitch/config/edgenetswitch.json \
  "${ENS_GUEST_USER}@127.0.0.1:~/config/edgenetswitch.json"
```

Replace the two variable values; if your container workspace differs, substitute its actual repository path. These commands refresh the staged binary and JSON, not the installed `/opt` files. For an update, review any local configuration changes before copying and installing the JSON; the commands replace the staging copies too. Continue with [section 4](#4-install-and-manage-the-systemd-service) after stopping the existing service; do not repeat the optional manual run below against an active service.

Before the manual startup below, stop any existing systemd instance with `sudo systemctl stop edgenetswitch.service` and wait for it to finish. Do not launch the manual daemon alongside an active service.

**Guest terminal G1 — optional initial manual startup:**

```bash
cd ~
./EdgeNetSwitchDaemon
```

**Guest terminal G2:**

```bash
~/EdgeNetSwitchDaemon status
```

The recorded response contained `RUNNING` and `HEALTHY`. Stop the manual instance before setting up the service. In G2, use `ps -eo pid,args` to identify G1's `./EdgeNetSwitchDaemon`, then run `kill -TERM PID`, replacing `PID` with that observed process ID. This retains the recorded manual SIGTERM procedure; do not reuse the historical PID. Wait for `daemon stopped`. Run only one daemon: the control socket has a fixed pathname.

## 4. Install and manage the systemd service

The manual daemon from section 3 must be stopped. If repeating deployment over an existing service, use `sudo systemctl stop edgenetswitch.service` before replacing the executable or configuration; wait for shutdown to complete. On a first installation there is no service to stop yet.

**Guest:**

```bash
sudo install -d -o root -g root -m 755 /opt/edgenetswitch /opt/edgenetswitch/config
sudo install -m 755 ~/EdgeNetSwitchDaemon /opt/edgenetswitch/EdgeNetSwitchDaemon
sudo install -m 644 ~/config/edgenetswitch.json /opt/edgenetswitch/config/edgenetswitch.json
```

### Prepare writable logs — documented fresh-installation fix

Run as the **normal guest login that will run the service**, not a root login; `id -u` must be nonzero. The root-owned deployment directory is intentionally not writable by this account. Existing files can be writable individually, but a non-root service cannot create missing files there. Source inspection identifies two separate relative paths: the exporter opens `telemetry.log`; the supplied configuration sets the application logger to `edgenetswitch.log`.

With the service/manual daemon stopped, prepare both files. Inspect existing paths first; proceed only if they are absent or ordinary files, not symlinks or directories:

```bash
ENS_SERVICE_USER="$(id -un)"
ENS_SERVICE_GROUP="$(id -gn)"
sudo touch /opt/edgenetswitch/telemetry.log /opt/edgenetswitch/edgenetswitch.log
sudo chown "${ENS_SERVICE_USER}:${ENS_SERVICE_GROUP}" \
  /opt/edgenetswitch/telemetry.log /opt/edgenetswitch/edgenetswitch.log
sudo chmod 600 /opt/edgenetswitch/telemetry.log /opt/edgenetswitch/edgenetswitch.log
test -w /opt/edgenetswitch/telemetry.log && test -w /opt/edgenetswitch/edgenetswitch.log
ls -ld /opt/edgenetswitch
ls -l /opt/edgenetswitch/telemetry.log /opt/edgenetswitch/edgenetswitch.log
```

[`touch`](https://manpages.debian.org/trixie/coreutils/touch.1.en.html) creates a missing file without truncating an existing one, but updates timestamps. The explicit ownership and mode permit only the service account to read/write each log; the directory and executable remain root-owned. Repeat this preparation safely on updates without deleting either log. If you changed `log.file`, prepare that actual application-log path instead. This fills the original setup gap; its clean-machine execution remains unverified.

### Install and start the unit

Create the unit with `sudo nano /etc/systemd/system/edgenetswitch.service`, save it and exit. Use the recorded unit below. Replace `YOUR_DEBIAN_LOGIN` and `YOUR_DEBIAN_GROUP` with an existing normal account and its group. The experiment used the normal guest login for both service and CLI.

```ini
[Unit]
Description=EdgeNetSwitch Network Runtime
After=network.target

[Service]
Type=simple
User=YOUR_DEBIAN_LOGIN
Group=YOUR_DEBIAN_GROUP
WorkingDirectory=/opt/edgenetswitch
ExecStart=/opt/edgenetswitch/EdgeNetSwitchDaemon
Restart=on-failure
RestartSec=2s
KillSignal=SIGTERM
TimeoutStopSec=30s

[Install]
WantedBy=multi-user.target
```

The unit retains the tested settings. `User`/`Group` must match the account that owns the prepared logs; use `id -un` / `id -gn` to obtain the values. `Restart=on-failure` requests restart after failure with a two-second delay; `KillSignal=SIGTERM` requests orderly termination. The working directory resolves configuration and relative log paths. The daemon does not explicitly chmod its control socket; the notes did not establish a restrictive socket-permission policy. If CLI access fails, inspect ownership and run as the service login rather than granting world write access.

**Guest:**

```bash
sudo systemctl daemon-reload
sudo systemd-analyze verify edgenetswitch.service
sudo systemctl start edgenetswitch.service
/opt/edgenetswitch/EdgeNetSwitchDaemon status
```

[`Type=simple`](https://www.freedesktop.org/software/systemd/man/latest/systemd.service.html) activation can precede control-socket readiness. Retry the independent CLI query after startup and require `RUNNING` / `HEALTHY` before continuing. An initial connection failure alone does not prove a crash. If it persists, inspect:

```bash
systemctl status edgenetswitch.service --no-pager
sudo journalctl -u edgenetswitch.service -b --no-pager -n 60 -o cat
```

A failed/restarting process or configuration error needs correction; an active process with a later successful CLI response indicates startup timing. Health does not prove exporter success or UDP binding; sections 6–7 check those separately. Once ready, enable boot startup:

```bash
sudo systemctl enable edgenetswitch.service
```

**Guest — lifecycle checks:**

```bash
systemctl show edgenetswitch.service -p MainPID
sudo systemctl restart edgenetswitch.service
systemctl show edgenetswitch.service -p MainPID -p ActiveState -p SubState
sudo journalctl -u edgenetswitch.service --no-pager -n 60 -o cat
```

Look for SIGTERM teardown, `daemon stopped`, then the new start for your old/new PIDs. The 60-line journal tail is only a quick inspection: it may omit the shutdown sequence once more logs arrive. Inspect a wider interval before concluding that records are missing or using older records as evidence. The notes observed PID 594 → 691; your PIDs will differ. Manual restart does not verify automatic crash recovery, and the 30-second stop timeout is not a deterministic-shutdown guarantee.

Use `sudo systemctl stop edgenetswitch.service` to stop. For boot validation:

```bash
sudo reboot
```

Reconnect from macOS with the section 2 SSH command, then in the **guest**:

```bash
systemctl is-enabled edgenetswitch.service
systemctl status edgenetswitch.service --no-pager
/opt/edgenetswitch/EdgeNetSwitchDaemon status
```

Retry CLI startup timing as above; require the independent `RUNNING` / `HEALTHY` response.

## 5. CLI and the two-port model

The same executable runs the daemon without arguments or sends a CLI command with an argument. There is no separate `edgenetctl`; even `help` and `version` require the running daemon.

**Guest — service login:**

```bash
/opt/edgenetswitch/EdgeNetSwitchDaemon status
/opt/edgenetswitch/EdgeNetSwitchDaemon health
/opt/edgenetswitch/EdgeNetSwitchDaemon packet-stats:json
/opt/edgenetswitch/EdgeNetSwitchDaemon show:mac-table
/opt/edgenetswitch/EdgeNetSwitchDaemon ingress-stats
/opt/edgenetswitch/EdgeNetSwitchDaemon transport-stats:json
/opt/edgenetswitch/EdgeNetSwitchDaemon show-config
/opt/edgenetswitch/EdgeNetSwitchDaemon fd-status
/opt/edgenetswitch/EdgeNetSwitchDaemon version
/opt/edgenetswitch/EdgeNetSwitchDaemon help
```

See the [CLI reference](../reference/cli-commands.md) for the full command set. CLI JSON includes logger prefixes. In `ControlDispatch.cpp`, `version=1.2.0`, `protocol=1.2` and `build=debug` are hard-coded response values: the first is reported application-version metadata, the second a separate protocol field. This stale metadata is not derived from the v2.5 deployment milestone or CMake Release mode. It remains an implementation discrepancy; no source change is made here.

| Logical port | UDP ingress | UDP egress peer |
|---|---|---|
| Port 1 | `0.0.0.0:9001` | `127.0.0.1:9101` |
| Port 2 | `0.0.0.0:9002` | `127.0.0.1:9102` |

MAC addresses are fields inside a textual UDP payload. Source MACs are learned against logical ports; IP addresses and UDP ports belong to the transport. This does not switch actual Ethernet frames. All tests below run inside the guest over loopback.

## 6. Repeat the recorded UDP tests

Use **Bash** in the guest terminals: `/dev/udp` is a Bash feature, not a POSIX `sh` command. The recorded receiver syntax is `nc -u -l -p`; section 2 selects `netcat-openbsd`, whose [Debian manual](https://manpages.debian.org/trixie/netcat-openbsd/nc.openbsd.1.en.html) supports these options. Check `nc -h` identifies the OpenBSD implementation if another Netcat was installed previously. Start receivers before sending; the original notes do not establish their exact historical startup order. Keep the same daemon running across both tests; if it restarts, restart the listeners too.

### Broadcast

**Guest terminal G1 — keep running:**

```bash
nc -u -l -p 9102
```

**Guest terminal G2 — verify both UDP 9001/9002 sockets belong to the service daemon before sending:**

```bash
systemctl show edgenetswitch.service -p MainPID
sudo ss -lunp | grep EdgeNetSwitch
```

Then send and inspect:

```bash
printf 'id=3000;src=aa:aa:aa:aa:aa:aa;dst=ff:ff:ff:ff:ff:ff;payload=real-udp-test' > /dev/udp/127.0.0.1/9001
/opt/edgenetswitch/EdgeNetSwitchDaemon packet-stats:json
/opt/edgenetswitch/EdgeNetSwitchDaemon transport-stats:json
```

G1 should display the sent text (without an added newline). Inspect forwarding evidence in the **guest**:

```bash
sudo journalctl -u edgenetswitch.service -b --no-pager -o cat | \
  grep -E 'PacketProcessed:|ForwardingDecisionMade:' | tail -n 20
```

Find `packet_id=3000` in `PacketProcessed`, then match its `lifecycle_id` to `action=Flood egress_ports=[2]`. Counters can lag an immediate query; compare before/after values on your own run. Successful UDP send counters alone do not establish receiver delivery.

### Known unicast

**Guest terminal G3 — start before sending:**

```bash
nc -u -l -p 9101
```

**Guest terminal G2:**

```bash
printf 'id=3001;src=aa:aa:aa:aa:aa:aa;dst=ff:ff:ff:ff:ff:ff;payload=learn-aa' > /dev/udp/127.0.0.1/9001
/opt/edgenetswitch/EdgeNetSwitchDaemon show:mac-table
```

Wait until AA is learned on port 1, then send:

```bash
printf 'id=3002;src=bb:bb:bb:bb:bb:bb;dst=aa:aa:aa:aa:aa:aa;payload=real-known-unicast' > /dev/udp/127.0.0.1/9002
/opt/edgenetswitch/EdgeNetSwitchDaemon packet-stats:json
/opt/edgenetswitch/EdgeNetSwitchDaemon transport-stats:json
```

G3 should display packet 3002. In the original manual-run logs, its lifecycle had `action=ForwardToPorts egress_ports=[1]`. For a service run, inspect the journal and correlate the packet's `PacketProcessed` lifecycle ID with its forwarding decision. Delivery alone cannot distinguish known-unicast lookup from flooding in a two-port topology.

**Guest — optional, separate synthetic test after the real UDP checks:**

```bash
/opt/edgenetswitch/EdgeNetSwitchDaemon send-packet:learn
```

`send-packet:learn` is the separately recorded synthetic test. It bypasses UDP ingress, so do not use it as proof of real UDP receive behavior. Further synthetic modes are described in the CLI reference.

## 7. Validate telemetry and controlled shutdown

### Recorded result

In the experiment, `/opt/edgenetswitch/telemetry.log` already existed as `root:root`, mode `644`, while the service used the normal guest account. Earlier service starts logged:

```text
FileTelemetryExporter: failed to open file: telemetry.log
```

Changing ownership to the service account and restarting corrected that issue. No open error appeared in the inspected journal for the later `20:30:11` startup. Following controlled stop, size had increased from **94,743 to 150,182 bytes**, with modification time `2026-11-28 20:32:12 +0300` and new tick records. The service was started again and eventually reported `RUNNING` / `HEALTHY`. The separate application-log write was not verified in that experiment. [Section 4](#4-install-and-manage-the-systemd-service) now supplies explicit preparation for both files.

### Repeatable inspection — documented procedure

Run as the service login. Capture metadata **after** file preparation, record the startup interval before restarting, then allow the service to produce samples. This procedure adds explicit inspection commands; the historical results above were not obtained by a recorded execution of this entire block:

```bash
ENS_TELEMETRY_SINCE="$(date '+%Y-%m-%d %H:%M:%S')"
stat -c '%n size=%s owner=%U:%G mode=%a mtime=%y' \
  /opt/edgenetswitch/telemetry.log /opt/edgenetswitch/edgenetswitch.log
tail -n 5 /opt/edgenetswitch/telemetry.log
sudo systemctl restart edgenetswitch.service
/opt/edgenetswitch/EdgeNetSwitchDaemon status
```

Retry status if startup is still in progress. After a sampling interval, stop cleanly and inspect:

```bash
sudo systemctl stop edgenetswitch.service
sudo journalctl -u edgenetswitch.service --since "$ENS_TELEMETRY_SINCE" --no-pager -o cat | \
  grep -E 'FileTelemetryExporter:|SHUTDOWN|Control socket closed|all descriptors released cleanly|daemon stopped'
stat -c '%n size=%s owner=%U:%G mode=%a mtime=%y' \
  /opt/edgenetswitch/telemetry.log /opt/edgenetswitch/edgenetswitch.log
tail -n 5 /opt/edgenetswitch/telemetry.log
tail -n 5 /opt/edgenetswitch/edgenetswitch.log
sudo ss -lunp | grep EdgeNetSwitch
ls -l /tmp/edgenetswitch.sock
```

Compare sizes, timestamps and actual new records against your baseline; do not expect the historical sizes. Look for `uptime_ms`, `tick_count`, `queue_size` and `dropped` samples and inspect exporter errors. Check the distinct application log contains this run's log lines; its logger can continue on stdout if the file did not open. After successful shutdown, the daemon's UDP sockets/control socket should be absent (`grep` finds nothing; `ls` reports no socket). The raw FD cleanup log covers descriptors tracked by `FdRegistry`, not every process descriptor.

Source inspection shows buffered append output and exporter-destructor flush/close, after export-manager shutdown. The manager's stop message alone is not file-content proof. Growth may include writes before shutdown and destructor flushing; it is not attributable exclusively to `flush()`. These observations do not establish `fsync()`-level or power-loss durability. `HEALTHY` does not include exporter success.

Leave the service running after inspection:

```bash
sudo systemctl start edgenetswitch.service
/opt/edgenetswitch/EdgeNetSwitchDaemon status
```

Retry until the independent status query reports `RUNNING` / `HEALTHY`.

## 8. Troubleshooting and next validation

Use the recorded inspections: service status, journal, CLI status and `ss`. On the QEMU console, check `ip -br addr`, `ip route`, `/etc/network/interfaces`, SSH service state and TCP 22 listening.

The experiment corrected an `enp0s2` DHCP stanza to the actual `enp0s1`. Only if your own console inspection shows that mismatch, back up and edit the DHCP stanza:

```bash
sudo cp -p /etc/network/interfaces /etc/network/interfaces.before-edgenetswitch
sudo nano /etc/network/interfaces
```

Preserve loopback and change the existing primary `allow-hotplug` / `iface ... inet dhcp` names to the interface shown by `ip -br addr`; do not add a duplicate stanza. In the recorded case, then run `sudo ifup enp0s1`. Recheck address, route and DNS before guest package installation or SSH. The cause of the interface-name change was not established. UEFI boot and AF_VSOCK observations remain documented in the development notes; no universal repair procedure was established.

A second-machine validation must still exercise tool installation, a newly created Dev Container, the pinned ISO/firmware combination, guest packages, repeated deployment, both prepared log files, readiness, reboot and the UDP checks as one complete sequence. These setup instructions are now documented, but that independent run has not been performed.

Windows and Intel Mac host setup are outside the verified scope. The macOS HVF, Homebrew firmware paths and Cocoa options here must not be presented as portable commands. No Windows launch recipe has been tested for EdgeNetSwitch.
