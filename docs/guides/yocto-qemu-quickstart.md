# EdgeNetSwitch v3.0 — Yocto 6.0 and QEMU Quickstart

## 1. Overview

Build `edgenetswitch-image` for ARM64, boot it on QEMU's `virt` board and verify automatic startup, CLI access, UDP forwarding and telemetry. BitBake builds the daemon and installs its package into the root filesystem. The guest needs no manual application deployment.

Use two terminals in the **same Dev Container**. Terminal A builds and runs QEMU. Its input switches between the guest serial console and the QEMU monitor. Terminal B sends a UDP datagram from Linux. Run blocks in order and stop on a failed check.

**What was tested**

- **Recorded v3.0 run** — application and image builds, writable EXT4 boot, service lifecycle, a second boot and an incremental rebuild.
- **Checked separately** — anonymous project and submodule cloning, Ubuntu package installation and locale setup in a disposable container, Yocto release tags, the OE-Core patch, fresh metadata configuration, recipe discovery, package and image inspection, decompression and guest checks in QEMU snapshot mode.
- **Still unverified** — the full sequence from a fresh VS Code Dev Container through a clean image build and boot.

## 2. Prerequisites

- **Required for this workflow** — Apple Silicon macOS with Git 2.23+ (`git switch`), Docker Desktop running, VS Code and the Dev Containers extension. Allow network access for Git, Ubuntu packages and BitBake downloads. The validated Linux build host was an ARM64 (`aarch64`) Ubuntu 24.04 LTS container. Other hosts have not been validated here.
- **Storage and permissions** — Keep the checkout writable at `/workspaces/EdgeNetSwitch`. Use the container's case-sensitive Linux filesystem for `/opt/yocto` and run BitBake as `ubuntu`. The [Dev Container](../../.devcontainer/devcontainer.json) supplies the Ubuntu base, development tools and `NET_ADMIN`/`SYS_ADMIN` capabilities. It does not persist `/opt/yocto` across container replacement. Keep the same container between sessions or back up that directory first.
- **Sizing** — The successful build had 11 logical CPUs, 7.7 GiB RAM, 1 GiB swap and 411 GiB initially free under `/opt`. Aim for roughly 11 logical CPUs with the parallelism limits in section 5. For a new build host, budget 32 GB RAM and at least 140 GB free disk following the [Yocto 6.0 Quick Build guidance](https://docs.yoctoproject.org/6.0/brief-yoctoprojectqs/index.html). EdgeNetSwitch minimums have not been measured. Check the resources available **inside Docker**.

## 3. Clone and prepare EdgeNetSwitch

**macOS host** — Start in a directory without an existing `EdgeNetSwitch` folder. Check out the published v3.0 integration revision containing both recipes and initialize its submodules.

```bash
docker info
git clone https://github.com/togunchan/EdgeNetSwitch.git
cd EdgeNetSwitch
git switch --detach 9cdafd751cd18cef412386e14a3ed15577d4e846
git submodule update --init --recursive
git submodule status
```

Expect `f80956a` for Catch2 and `75d9166` for nlohmann_json, with no leading `-` or `+`. The Release recipe disables tests, so CMake skips Catch2 but still requires nlohmann_json.

Open the `EdgeNetSwitch` folder in VS Code. Run **Dev Containers: Reopen in Container** and wait for the post-create command to finish.

**Dev Container A · root** — Verify the mount and files, then install the Ubuntu build packages. The list includes `python3-websockets` from the validated installation. Yocto supplies the QEMU binary.

```bash
cd /workspaces/EdgeNetSwitch
ls CMakeLists.txt LICENSE config/edgenetswitch.json \
    third_party/nlohmann_json/CMakeLists.txt third_party/Catch2/CMakeLists.txt
cd yocto/meta-edgenetswitch
ls conf/layer.conf recipes-core/images/edgenetswitch-image.bb \
    recipes-edgenetswitch/edgenetswitch/edgenetswitch_3.0.bb \
    recipes-edgenetswitch/edgenetswitch/files/edgenetswitch.service
```

```bash
apt-get update
apt-get install -y build-essential chrpath cpio debianutils diffstat file gawk \
    gcc git iputils-ping libacl1 libcrypt-dev locales python3 python3-git \
    python3-jinja2 python3-pexpect python3-pip python3-subunit python3-websockets \
    socat texinfo unzip wget xz-utils zstd
sed -i 's/^# *en_US.UTF-8 UTF-8$/en_US.UTF-8 UTF-8/' /etc/locale.gen
locale-gen
locale -a | grep -i '^en_US\.utf8$'
id ubuntu
install -d -o ubuntu -g ubuntu /opt/yocto
nproc
free -h
df -h /opt/yocto
su - ubuntu
```

## 4. Prepare Yocto 6.0 Wrynose

**Ubuntu build user · A** — Check Git access and write permissions as `ubuntu`. `externalsrc` creates links in the checkout and uses Git to track changes in the project and its submodules.

```bash
id -un
uname -m
cd /workspaces/EdgeNetSwitch
test -w /opt/yocto && test -w . && test -w .git && test -w .git/objects &&
    git rev-parse HEAD &&
    git submodule foreach 'git rev-parse HEAD && test -w "$(git rev-parse --git-path objects)"' &&
    echo "Workspace writable"
```

Expect `ubuntu`, `aarch64`, the three revision prefixes `9cdafd7`, `f80956a` and `75d9166`, then `Workspace writable`. If any are missing or Git reports dubious ownership, [resolve access](#16-troubleshooting) before continuing.

Start with an empty `/opt/yocto`. Clone the two sibling repositories once and verify their release commits.

```bash
cd /opt/yocto
mkdir -p layers
git clone -b yocto-6.0 https://git.openembedded.org/bitbake layers/bitbake
git clone -b yocto-6.0 https://git.openembedded.org/openembedded-core layers/openembedded-core
git -C layers/bitbake rev-parse HEAD
git -C layers/openembedded-core rev-parse HEAD
```

| Repository | Required `yocto-6.0` commit |
| --- | --- |
| BitBake | `33581c84f3a85008239acbd940501a35de48dc91` |
| OpenEmbedded-Core (OE-Core) | `42fa856a00ac16b2a7a83d7ecfa60a5be192b16c` |

Stop if either hash differs. This build uses OE-Core's `nodistro` defaults. Skip Meta-Yocto and Poky.

### Apply the OE-Core timestamp fix once

The pinned OE-Core revision still walks mutable `.git` directories during timestamp discovery. With local sources this can fail `do_deploy_source_date_epoch` or change `SOURCE_DATE_EPOCH`. The accepted [upstream correction](https://git.openembedded.org/openembedded-core/commit/?id=75cfdaea00fd56d59cc121695e43d20873c12d4a) is absent from this release.

**Ubuntu build user · A** — On the clean release checkout, fetch the commit and its parent. Apply only the production file diff to match the verified build. This leaves the release HEAD in place with one local modification.

```bash
cd /opt/yocto/layers/openembedded-core
fix=75cfdaea00fd56d59cc121695e43d20873c12d4a
git fetch --no-tags --depth=2 origin "$fix" &&
git diff "$fix^" "$fix" -- meta/lib/oe/reproducible.py > ../oe-git-metadata.patch &&
git apply --check ../oe-git-metadata.patch &&
git apply ../oe-git-metadata.patch &&
git diff -- meta/lib/oe/reproducible.py
git hash-object meta/lib/oe/reproducible.py
```

Expect three added lines that remove `.git` from `dirs` and file hash `424c627947cd1048efd778470de5c2919816d376`. On an existing checkout, run the hash check first and skip patching if it matches. If the check fails, inspect the diff before continuing.

### Initialize each build shell

**Ubuntu build user · A** — Run this block now and in every new build terminal after `su - ubuntu`. The first run creates the default configuration. Later runs reuse it.

```bash
export LANG=en_US.UTF-8 LC_ALL=en_US.UTF-8
cd /opt/yocto
source layers/openembedded-core/oe-init-build-env
pwd
bitbake --version
```

Expect `/opt/yocto/build` and BitBake `2.18.0`. All following Ubuntu build commands assume this initialized Bash shell.

## 5. Configure the build

**Ubuntu build user · A** — Run once in the new build directory. Append to the generated `conf/local.conf` and let `bitbake-layers` update `conf/bblayers.conf`. `MACHINE =` overrides the template's `MACHINE ??=` default. The explicit systemd and IPK settings match the defaults already effective in the validated build.

```bash
cd /opt/yocto/build
cat >> conf/local.conf <<'EOF'

MACHINE = "qemuarm64"
INIT_MANAGER = "systemd"
PACKAGE_CLASSES = "package_ipk"
BB_NUMBER_THREADS = "4"
PARALLEL_MAKE = "-j 3"
INHERIT += "externalsrc"
EXTERNALSRC:pn-edgenetswitch = "/workspaces/EdgeNetSwitch"
EOF

bitbake-layers add-layer /workspaces/EdgeNetSwitch/yocto/meta-edgenetswitch
cat conf/bblayers.conf
```

The two `BBLAYERS` paths should be `/opt/yocto/layers/openembedded-core/meta` and `/workspaces/EdgeNetSwitch/yocto/meta-edgenetswitch`. The thread limits are starting values for the recorded memory budget.

The [layer](../../yocto/meta-edgenetswitch/conf/layer.conf), [application recipe](../../yocto/meta-edgenetswitch/recipes-edgenetswitch/edgenetswitch/edgenetswitch_3.0.bb), [unit](../../yocto/meta-edgenetswitch/recipes-edgenetswitch/edgenetswitch/files/edgenetswitch.service) and [image recipe](../../yocto/meta-edgenetswitch/recipes-core/images/edgenetswitch-image.bb) live in EdgeNetSwitch. The two build configuration files and OE-Core fix live outside it. `EXTERNALSRC` points at the **project root**, including local edits. The recipe relies on that checkout for the C++ sources, submodules, license and JSON.

## 6. Build and inspect the application

**Ubuntu build user · A** — Check discovery and effective values before compiling.

```bash
cd /opt/yocto/build
bitbake-layers show-layers
bitbake-layers show-recipes edgenetswitch edgenetswitch-image
for v in MACHINE TARGET_ARCH INIT_MANAGER PACKAGE_CLASSES DISTRO; do
    bitbake-getvar --value "$v"
done
bitbake-getvar -r edgenetswitch --value EXTERNALSRC
```

Expect layers `core` (5) and `edgenetswitch` (6), recipes `edgenetswitch` 3.0 and `edgenetswitch-image` 1.0, then `qemuarm64`, `aarch64`, `systemd`, `package_ipk`, `nodistro` and `/workspaces/EdgeNetSwitch`.

Build the existing CMake Release recipe with testing and sanitizers off.

```bash
bitbake edgenetswitch
```

After a successful build, inspect the packaged ELF and the main IPK without installing it on Ubuntu.

```bash
oe-pkgdata-util list-pkg-files edgenetswitch
work=$(bitbake-getvar -r edgenetswitch --value WORKDIR)
file "$work/package/usr/bin/EdgeNetSwitchDaemon"
pkg=tmp/deploy/ipk/cortexa57/edgenetswitch_3.0-r0_cortexa57.ipk
ar p "$pkg" control.tar.gz | tar -xzOf - ./control
ar p "$pkg" data.tar.zst | tar --zstd -tvf -
```

Check for an AArch64 ELF, IPK architecture `cortexa57` and these target paths.

```text
/usr/bin/EdgeNetSwitchDaemon
/etc/edgenetswitch/edgenetswitch.json
/usr/lib/systemd/system/edgenetswitch.service
/usr/lib/systemd/system-preset/98-edgenetswitch.preset
/var/lib/edgenetswitch/config -> /etc/edgenetswitch
```

## 7. Build the custom Linux image

**Ubuntu build user · A** — The image extends `core-image-minimal` with EdgeNetSwitch and `iproute2`.

```bash
cd /opt/yocto/build
bitbake edgenetswitch-image
```

Continue only after BitBake reports success. A failed build can leave older artifacts in place.

```bash
cd /opt/yocto/build/tmp/deploy/images/qemuarm64
base=edgenetswitch-image-qemuarm64.rootfs
ls -lh Image "$base.ext4.zst" "$base.manifest" "$base.qemuboot.conf"
file -L Image
grep -E '^(edgenetswitch|iproute2|systemd) ' "$base.manifest"
```

Under `/opt/yocto/build/tmp/deploy/images/qemuarm64/`, `Image` is the ARM64 kernel, `.ext4.zst` the compressed disk, `.qemuboot.conf` the machine and boot settings and `.manifest` the installed package list. The v3.0 manifest contained these entries.

```text
edgenetswitch cortexa57 3.0-r0
iproute2 cortexa57 6.19.0-r0
systemd cortexa57 1:259.5-r0
```

## 8. Prepare the writable root filesystem

**Ubuntu build user · A** — With QEMU stopped, resolve the stable symlink first. The tested `zstd` refused the symlink itself. Keep the compressed original and write a separate, consistently named disk for `runqemu`.

```bash
cd /opt/yocto/build/tmp/deploy/images/qemuarm64
disk=edgenetswitch-image-qemuarm64.rootfs.ext4
compressed=$(readlink -e "$disk.zst") &&
    test -f "$compressed" &&
    test ! -e "$disk" &&
    zstd -d -k "$compressed" -o "$disk" &&
    file "$disk"
```

Require `file` to report an ext4 filesystem. If the disk already exists, the guard skips extraction. To boot a new image, [back up the old disk](#refresh-after-source-or-recipe-changes) with QEMU stopped and repeat this step.

## 9. Boot EdgeNetSwitch in QEMU

**Ubuntu build user · A** — Run from the initialized build directory. Check that `ROOTFS` in the launch output names the writable `edgenetswitch-image-qemuarm64.rootfs.ext4`.

```bash
cd /opt/yocto/build
runqemu qemuarm64 edgenetswitch-image ext4 nographic slirp
```

`nographic` connects this terminal to the serial console. `slirp` provides QEMU user-mode networking with DHCP inside the container. The validated guest used four Cortex-A57 virtual CPUs, 256 MiB RAM and systemd.

Wait for `root@qemuarm64:~#`. The image enables `serial-autologin-root` and `empty-root-password` on `qemuarm64`. If prompted, enter `root` with no password. **Development only** — passwordless console access, a root service and debug logging are unsuitable for production.

**QEMU guest · A** — Expect `aarch64` and, in the validated build, `6.18.24-yocto-standard`.

```sh
uname -m
uname -r
```

## 10. Verify automatic service startup

**QEMU guest · A** — Check before any manual start. The service should already have a nonzero PID.

```sh
systemctl is-enabled edgenetswitch
systemctl is-active edgenetswitch
systemctl status edgenetswitch --no-pager
systemctl show edgenetswitch -p MainPID
EdgeNetSwitchDaemon status
EdgeNetSwitchDaemon health
```

The following excerpts omit timestamps and log prefixes.

```text
enabled
active
Active: active (running)
MainPID=187
state=RUNNING
operational_health=HEALTHY
alive=true
```

PIDs vary. With `Type=simple`, systemd can report activation before the control socket is ready. Retry the CLI after a short wait. If it still fails, inspect the journal in [section 14](#14-manage-the-service-lifecycle).

## 11. Validate the control plane

**QEMU guest · A** — `/usr/bin/EdgeNetSwitchDaemon` runs the service without arguments. With a command it connects to `/tmp/edgenetswitch.sock`. Even `help` needs the running service. Do not start a second instance.

```sh
EdgeNetSwitchDaemon help
EdgeNetSwitchDaemon metrics
EdgeNetSwitchDaemon show-config
EdgeNetSwitchDaemon ingress-stats
EdgeNetSwitchDaemon packet-stats
EdgeNetSwitchDaemon transport-stats
```

`status` reports operational health, `health` reports heartbeat liveness and `metrics` reports uptime and ticks. Check `udp.enabled=true`, `ingress_socket_count=2` and both listeners below. Record the packet and transport counters as the baseline for the next step.

| Logical port | Guest UDP listener | Guest egress peer |
| --- | --- | --- |
| 1 | `0.0.0.0:9001` | `127.0.0.1:9101` |
| 2 | `0.0.0.0:9002` | `127.0.0.1:9102` |

## 12. Validate UDP networking

**QEMU guest · A** — Confirm that the guest has a DHCP address. The tested interface was `eth0` at `10.0.2.15`.

```sh
ip -4 addr
```

Press **Ctrl+A**, release both keys, then press **c**. Wait for `(qemu)`.

**QEMU monitor · A** — Forward UDP from container loopback port 19001 to guest port 9001 once per QEMU process.

```text
hostfwd_add net0 udp:127.0.0.1:19001-:9001
info usernet
```

Check for `UDP[HOST_FORWARD]` from `127.0.0.1:19001` to `10.0.2.15:9001`. Press **Ctrl+A**, then **c** again and press Enter to return to the guest prompt.

**Dev Container · B** — Open a second VS Code terminal in the same container. Its loopback address belongs to the Linux system running QEMU. No BitBake setup is needed. Send one textual datagram with a numeric ID, source MAC, broadcast destination and nonempty payload.

```bash
python3 - <<'PY'
import socket

packet = b"id=1;src=00:11:22:33:44:55;dst=ff:ff:ff:ff:ff:ff;payload=Hello EdgeNetSwitch"
with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as sock:
    print(sock.sendto(packet, ("127.0.0.1", 19001)), "bytes sent")
PY
```

**QEMU guest · A** — After terminal B reports `76 bytes sent`, allow a moment for processing and snapshot publication. Repeat the queries if needed.

```sh
EdgeNetSwitchDaemon ingress-stats
EdgeNetSwitchDaemon packet-stats
EdgeNetSwitchDaemon transport-stats
```

`ingress-stats` identifies sockets. Read ingress counts from `packet-stats`. For a quiet guest starting at zero, expect these results. Otherwise compare the changes against your baseline.

| Command | Selected fields |
| --- | --- |
| `packet-stats` | `ingress_packets=1`, `processed_packets=1`, `rx_packets=1` |
| `packet-stats` | `processing_gap=0`, `drops_total=0`, `forwarding_flood_decisions=1` |
| `transport-stats` | `tx_packets=1`, `tx_failed=0` |

The broadcast entered port 1 and flooded to port 2. `rx_packets` counts successful processing. `tx_packets` records a successful backend send toward guest loopback port 9102. Reception by a destination peer was **not independently verified**.

## 13. Validate telemetry

**QEMU guest · A** — The service runs in `/var/lib/edgenetswitch`. Its `config` symlink resolves the daemon's relative `config/edgenetswitch.json` to `/etc/edgenetswitch/edgenetswitch.json`. The exporter and application logger write separate files in the working directory.

```sh
EdgeNetSwitchDaemon metrics
ls -l /var/lib/edgenetswitch/
tail -n 3 /var/lib/edgenetswitch/telemetry.log
tail -n 3 /var/lib/edgenetswitch/edgenetswitch.log
```

Repeat after several seconds. Check for increasing `uptime_ms` and `tick_count`, exported `queue_size` and `dropped` values, and current application log messages. The exporter buffers writes and appends across starts. A new file can be empty or end mid-record until the next flush. Check again after stopping the service. A healthy status alone cannot establish that samples reached disk.

## 14. Manage the service lifecycle

**QEMU guest · A** — Compare the PID before and after a restart, then verify readiness.

```sh
systemctl show edgenetswitch -p MainPID
systemctl restart edgenetswitch
systemctl show edgenetswitch -p MainPID
sleep 2
EdgeNetSwitchDaemon status
```

Expect a new PID and `RUNNING` / `HEALTHY`. Stop through systemd to request SIGTERM and inspect the result before starting again.

```sh
systemctl stop edgenetswitch
systemctl show edgenetswitch -p ActiveState -p SubState -p MainPID -p Result -p ExecMainStatus
test ! -e /tmp/edgenetswitch.sock && echo "Control socket removed"
journalctl -u edgenetswitch -b --no-pager -n 30 -o cat
tail -n 3 /var/lib/edgenetswitch/telemetry.log
```

A successful stop produced these values.

```text
ActiveState=inactive
SubState=dead
MainPID=0
Result=success
ExecMainStatus=0
Control socket removed
```

Look for `SignalTerminate`, control socket closure, UDP receiver and packet processor shutdown, telemetry manager shutdown and `all descriptors released cleanly` for tracked descriptors. Omit `-n 30` if the journal tail is too short. Confirm complete telemetry records, then start the service.

```sh
systemctl start edgenetswitch
systemctl is-active edgenetswitch
sleep 2
EdgeNetSwitchDaemon status
```

## 15. Shut down and relaunch QEMU

**QEMU guest · A** — Power off cleanly. Wait for QEMU to exit and return to the Ubuntu prompt.

```sh
systemctl poweroff
```

**Ubuntu build user · A** — For a second boot of the same disk, keep the existing `.ext4`. In a new terminal, first repeat [shell initialization](#initialize-each-build-shell).

```bash
cd /opt/yocto/build
runqemu qemuarm64 edgenetswitch-image ext4 nographic slirp
```

**QEMU guest · A** — Before issuing any start command, repeat the startup checks.

```sh
systemctl is-enabled edgenetswitch
systemctl is-active edgenetswitch
EdgeNetSwitchDaemon status
```

Expect `enabled`, `active`, `RUNNING` and `HEALTHY`. Recreate the monitor rule in [section 12](#12-validate-udp-networking) for another UDP test.

### Refresh after source or recipe changes

**QEMU guest · A** — Power off again with `systemctl poweroff`. Wait for QEMU to exit. BitBake regenerates the compressed image, while the writable `.ext4` can still contain the old system. A service restart or a relaunch with that disk will not install the rebuilt files.

**Ubuntu build user · A** — Save the old disk outside the deployment directory first. Wait for the backup path before rebuilding.

```bash
cd /opt/yocto/build/tmp/deploy/images/qemuarm64
backup=$(mktemp -d /opt/yocto/guest-backup.XXXXXXXX) &&
    mv edgenetswitch-image-qemuarm64.rootfs.ext4 "$backup/" &&
    echo "Previous disk saved in $backup"
```

Repeat [section 7](#7-build-the-custom-linux-image) to rebuild and check the image, [section 8](#8-prepare-the-writable-root-filesystem) to extract a fresh disk and [section 9](#9-boot-edgenetswitch-in-qemu) to boot it. Verify the intended change in the guest. Previous guest edits and logs stay with the backup.

## 16. Troubleshooting

| Symptom | Check or recovery |
| --- | --- |
| `bitbake` or `runqemu` missing, or BitBake rejects root | Run `su - ubuntu` from the container root shell and repeat [shell initialization](#initialize-each-build-shell). Confirm `id -un` prints `ubuntu`. |
| Layer or recipe missing | Check `conf/bblayers.conf` and the files in section 3. If the project layer is absent, repeat the layer registration from section 5, then rerun section 6 discovery. |
| Missing JSON dependency or submodules | From the macOS repository root run `git submodule update --init --recursive`. Verify the mounted files in section 3. |
| Git reports `dubious ownership` | Check the reported path and mount ownership. For a trusted shared checkout only, run Git's suggested `safe.directory` command as `ubuntu` for that exact path. Repeat the section 4 checks. |
| Workspace not writable or wrong source path | Give `ubuntu` write access to the build directory, checkout and Git object directories. Git trust settings cannot grant write access. Check that `EXTERNALSRC` in section 6 points to `/workspaces/EdgeNetSwitch`. |
| `do_deploy_source_date_epoch` fails under `.git` | Verify the pinned OE-Core revision and [patched file hash](#apply-the-oe-core-timestamp-fix-once), then rerun the failed build. |
| `zstd` skips a symlink or QEMU cannot find EXT4 | Resolve the `.ext4.zst` link as shown in section 8 and use the stable output name. If the link is broken, first confirm the image build succeeded. |
| UDP counters unchanged | Check guest DHCP, both listeners and `info usernet`. Send from the same container. If 19001 is busy, choose a free UDP port in both the monitor rule and Python sender. |
| Optional guest tools unavailable | Use `ip -4 addr` and the daemon CLI inside the guest. Keep Python in terminal B. The test needs no guest Netcat or Python. |

## 17. Validation checklist

- [ ] BitBake sees both recipes, the ARM64 target, systemd, IPK and the correct source tree.
- [ ] The package contains the daemon, configuration, symlink, unit and preset. The manifest lists EdgeNetSwitch, iproute2 and systemd.
- [ ] QEMU boots the intended EXT4 disk. The service starts automatically and reports `RUNNING` / `HEALTHY` on both boots.
- [ ] The CLI shows both listeners. One broadcast adds one processed packet, one flood and one successful send without extra drops or send failures.
- [ ] New telemetry and application log records appear. Restart restores health. Stop succeeds and removes the socket.
- [ ] After a rebuild, the refreshed guest contains the intended change.

**Limits.** The recorded incremental image build reused 5,124 of 5,147 tasks and completed without failures. Independent bit-for-bit reproducibility and destination-peer delivery remain unverified. Recreating this build still requires the external checkout and the local OE-Core correction.
