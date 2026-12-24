# DFRoot for S21 Ultra (Snapdragon) — SM-G998U1 / `p3q`

Ephemeral root for the **Qualcomm Snapdragon** Samsung Galaxy S21 Ultra 5G
(**SM-G998U1 / `p3q`**, Android 15, build **G998U1UESJHZB1**, kernel
**5.4.274-qgki-30957850-abG998U1UESJHZB1**) on a **locked bootloader**, using the
DirtyFrag page-cache exploit (CVE-2026-43284) to load a patched KernelSU LKM.

> [!WARNING]
> Research / personal-use only. No warranty. Locked-bootloader friendly — **do not
> flash boot/bootloader partitions for this method.** Root is **ephemeral** and is
> cleared on every reboot. A failed module load can trigger a watchdog reboot; keep
> backups and know your Odin/recovery path. Use at your own risk.

## Status

- ✅ **DirtyFrag exploit lands on `p3q`** (Snapdragon 888 / FASTUH).
- ✅ **Patched KernelSU LKM loads** — `kernelsu` live in `/proc/modules`, no panic
  (the Samsung-DEFEX credential-sync crash that killed the stock o1s build on this
  kernel is fixed; see `docs/PORTING_NOTES.md`).
- ✅ **Stable shell root** — `/data/adb/ksu/bin/su` → `uid=0`, verified stable under
  repeated root use (from `adb`/a shell; not through the app's "Run as root" box, which
  uses the exploit's `sud` daemon and is unstable).
- ✅ **KernelSU manager "Working \<LKM\> [Jailbreak mode]"** — recognizes the module,
  reads kernel/device/SELinux state. Got here *without* the 650-command SELinux policy
  grind: `p3q` honors `permissive`, so **init-domain + permissive** carried it. Needed
  (see `docs/PORTING_NOTES.md`): un-stubbed init-domain transition in the kko, a manager
  **signature rehash** (kko rebuilt to trust the debug-signed manager), and an Android-15
  **writable-dex fix** (`DexReadOnlyGuard`).
- 🚧 **Per-app root grant (manager Superuser list)** — the last gap. The `:root:0` libsu
  root process loads (dex fix works) but its IPC bind-back to the manager hangs, so the
  Superuser list doesn't populate and the manager can block on splash. Deeper libsu issue,
  not the dex.

| Use root from… | Works now? |
|---|---|
| Laptop over `adb` (`/data/adb/ksu/bin/su`) | ✅ yes |
| KernelSU manager (status / kernel info) | ✅ "Working" |
| Per-app grant UI / arbitrary GUI root apps | 🚧 root-service bind hang |

## Lineage & credits

This is a **standalone port**, not a GitHub fork, because it descends from several
sources. Credit where due:

- **[diabl0w/DFRoot](https://github.com/diabl0w/DFRoot)** — the upstream DirtyFrag
  exploit (CVE-2026-43284) and the KernelSU-loader concept. The core security
  research this all stands on.
- **[kurtulusakyuz/dfroot-s21](https://github.com/kurtulusakyuz/dfroot-s21)** — the
  Samsung KernelSU LKM port for the S21 (`o1s` / SM-G991B, Exynos). This repo is
  **directly based on** that work — the entire `kernel-ksu/` Samsung KDP/RKP/DEFEX +
  SELinux layer, the manager, and the stager come from there.
- **[timschneeb/dirtyfrag-galaxy-s21ultra-root](https://github.com/timschneeb/dirtyfrag-galaxy-s21ultra-root)**
  — the S21 Ultra (`p3s` / SM-G998B, Exynos) port, whose findings guide the manager
  + live-SELinux approach being adapted here for Snapdragon.

**What this repo adds:** the `p3q` (Snapdragon / SM-G998U1 / Android 15) port — a
native rebuild against the G998U1 kernel with matching vermagic, a FASTUH-KDP-safe
DEFEX credential-sync guard, a minimal-load path for stable shell root, and the
rebranded app. See [`docs/PORTING_NOTES.md`](docs/PORTING_NOTES.md) for the full
engineering log.

## Build

Full reproducible steps are in [`docs/PORTING_NOTES.md`](docs/PORTING_NOTES.md).
Summary:

- **Kernel module** (`kernel-ksu/`): built with AOSP Clang `r383902b1` against the
  G998U1 open-source kernel (`p3q_usa_singlew_defconfig`), `LOCALVERSION`
  `-30957850-abG998U1UESJHZB1` to match the device vermagic exactly. The loadable
  artifact ships as `app/src/main/assets/kko`.
- **App**: `./build.sh` → `dirtyfrag.apk` (Android SDK + NDK; CMake builds the native
  exploit for `arm64-v8a`).

## Usage

1. Install the APK: `adb install -r dirtyfrag.apk`.
2. Open **DFRoot**, keep it **foreground and awake**.
3. Tap **Launch Root** → wait for `SUCCESS` (`kernelsu` in `/proc/modules`).
4. Tap **Load KernelSU** (minimal load; self-tests `su`).
5. Root shell from your laptop:
   ```sh
   adb shell /data/adb/ksu/bin/su -c id    # -> uid=0(root)
   ```

After any reboot, re-run from step 2 (root is ephemeral).

## Known limitations (inherent to the method)

These are properties of the DirtyFrag-on-locked-bootloader approach and apply here as
they do on the Exynos ports — getting the manager working brings **parity**, not
beyond:

- **Ephemeral**: reboot clears the module and any live SELinux changes; re-run the
  exploit.
- **Foreground-only exploit**: backgrounding the app during patching corrupts the
  carrier page cache (Samsung cgroup egress BPF drops the splice). Don't touch the
  phone while it patches; no overlapping runs.
- **`nopolicy=1` is required**: init-time policy publish / kprobe text-patching
  hard-reset this firmware. SELinux changes go through `KSU_IOCTL_SET_SEPOLICY`
  after load.
- **No Zygisk; no overlayfs near `/system`** (watchdog reset).
- **Firmware-specific**: offsets, vermagic and the patched module target
  G998U1UESJHZB1. Not drop-in for other builds.

## License

GPL-2.0 — inherited from diabl0w/DFRoot and KernelSU. See [`LICENSE`](LICENSE).
Prebuilt helper binaries (`ksud`, `busybox`, …) carry forward from the upstream S21
port under their respective licenses.
