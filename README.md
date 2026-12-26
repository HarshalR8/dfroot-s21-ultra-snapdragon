# DFRoot for S21 Ultra (Snapdragon) 🔓

**One-tap, no-wires root for the Snapdragon Galaxy S21 Ultra 5G — locked bootloader, nothing to flash.**

This is a temporary-root solution for the **Qualcomm Snapdragon** Samsung Galaxy S21
Ultra 5G (**SM-G998U1 / `p3q`**, Android 15, build **G998U1UESJHZB1**, kernel
**5.4.274-qgki-30957850-abG998U1UESJHZB1**). It uses the DirtyFrag page-cache exploit
(**CVE-2026-43284**) to load a natively-rebuilt KernelSU kernel module — so you get real
`uid=0` without unlocking the bootloader, without Odin, and without touching a single
partition.

Open the app, tap one button, you're root. That's the whole flow.

<p align="center">
  <img src="docs/screenshot-main.jpg" width="300" alt="DFRoot main screen: one Launch Root button, a root shell box, and the Keep awake toggle"/>
  &nbsp;&nbsp;
  <img src="docs/screenshot-superuser.jpg" width="300" alt="Superuser tab: a scrollable list of installed apps, each with a per-app root toggle"/>
</p>

> [!WARNING]
> **Research / personal-use only. No warranty — use at your own risk.** Root is
> **ephemeral**: it's gone on every reboot, which is by design and keeps things safe.
> This method never flashes boot or bootloader partitions, so your bootloader stays
> locked. Still, keep backups and know your Odin/recovery path just in case.

## What works today ✅

Everything below is running on real hardware, not in theory:

- **One-tap root** — tap **Launch Root** and the app runs the exploit *and* loads the
  kernel module in one shot. No second button, no manual steps.
- **Our own manager** — DFRoot *is* the KernelSU manager now. You don't need the
  separate KernelSU app installed at all; we bundle just the kernel module and its
  helpers and crown this app as the manager.
- **In-app Superuser tab** — a proper per-app grant screen (second screenshot). Flip a
  switch next to any app and it gets real root **live — no reboot required.**
- **"Run as root" shell** — the command box runs through real `su`, so it's stable
  (`id` → `uid=0`, clean exit).
- **No more reboots when locked** 🎉 — the two separate reboot bugs on this unit are
  both fixed (see [Stability](#stability-the-reboot-saga) below). There's a **Keep
  awake** toggle (on by default) that holds it together.

| Use root from… | Works? |
|---|---|
| The app's **Run as root** box | ✅ real `su`, `uid=0` |
| Any GUI app, toggled on in the **Superuser** tab | ✅ live, no reboot |
| A laptop over `adb` (`su -c …`) | ✅ yes |
| Survives screen-off / locked / unplugged | ✅ yes (Keep awake on) |

## How to use it

1. Install the APK: `adb install -r dirtyfrag.apk`
2. Open **DFRoot** and keep it on-screen.
3. Tap **Launch Root**. Wait for **`*** ROOT READY ***`** in the log — that's it, you're root.
4. Grant apps root from the **SUPERUSER** menu (top-right) — just toggle the ones you want.

Need a quick root command? Type it in the **root shell command** box and hit **Run as root**.

> Root is ephemeral, so after any reboot just open the app and tap **Launch Root** again.
> Keep **Start at boot** enabled if you'd like it to re-root itself automatically.

## Stability: the reboot saga

This unit had two *different* spontaneous-reboot bugs when left locked. Both are handled:

1. **Kernel-panic reboots** — DirtyFrag leaves some page-cache pages inconsistent;
   screen-off memory reclaim would evict a daemon's code page, the re-fault would fail
   (SIGBUS), and `vold`/`ueventd` dying took the phone down. **Fix:** `pinlock` mlocks
   the critical daemons' pages resident so they can never be evicted + bad-faulted.
   Runs automatically on load; costs ~10 MB RAM, no battery impact.
2. **Deep-idle / unplug resets** — a separate, *softer* reset (no kernel panic) that
   only happened **unplugged**: the SoC's deep power-collapse during suspend would reset
   the device on the charger-disconnect transition. **Fix:** the **Keep awake** toggle
   holds a kernel wakelock (`/sys/power/wake_lock`) so the phone stays out of that
   fragile deep-idle state — the same reason it was always rock-solid while charging.
   On by default; flip it off if you'd rather have maximum idle battery and don't mind
   the reboots when locked + unplugged.

## Lineage & credits 🙏

This is a **standalone port**, not a GitHub fork, because it draws from several places.
Huge thanks to the people whose work this stands on:

- **[diabl0w/DFRoot](https://github.com/diabl0w/DFRoot)** — the upstream DirtyFrag
  exploit (CVE-2026-43284) and the KernelSU-loader concept. The core research it all
  builds on.
- **[kurtulusakyuz/dfroot-s21](https://github.com/kurtulusakyuz/dfroot-s21)** — the
  Samsung KernelSU LKM port for the S21 (`o1s` / SM-G991B, Exynos). The entire
  `kernel-ksu/` Samsung KDP/RKP/DEFEX + SELinux layer, the manager, and the stager come
  from here.
- **[timschneeb/dirtyfrag-galaxy-s21ultra-root](https://github.com/timschneeb/dirtyfrag-galaxy-s21ultra-root)**
  — the S21 Ultra (`p3s` / SM-G998B, Exynos) port, whose findings guided the manager +
  live-SELinux approach adapted here for Snapdragon.

**What this port adds:** the `p3q` (Snapdragon / SM-G998U1 / Android 15) work — a native
rebuild against the G998U1 kernel with matching vermagic, a FASTUH-KDP-safe DEFEX
credential-sync guard, the one-tap exploit-and-load flow, DFRoot rebuilt as the KernelSU
manager with a working **in-app Superuser tab** doing **live per-app grants**, and the
two reboot fixes above. Full engineering log in
[`docs/PORTING_NOTES.md`](docs/PORTING_NOTES.md).

> 🏆 This port is listed as a **hardware-tested** device on the
> [Awesome Temporary Root](https://awesome-temporary-root.pages.dev/devices/?q=s21+ultra)
> project.

## Build

Full reproducible steps live in [`docs/PORTING_NOTES.md`](docs/PORTING_NOTES.md). The short version:

- **Kernel module** (`kernel-ksu/`): AOSP Clang `r383902b1` against the G998U1
  open-source kernel (`p3q_usa_singlew_defconfig`), with `LOCALVERSION`
  `-30957850-abG998U1UESJHZB1` to match the device vermagic exactly. Built so that
  `df.root` is the crowned manager. The artifact ships as `app/src/main/assets/kko`.
- **App**: `./build.sh` → `dirtyfrag.apk` (Android SDK + NDK; CMake builds the native
  exploit for `arm64-v8a`).

## Advanced: granting apps from the CLI

The in-app Superuser tab is the easy way, but you can also grant over `adb` once rooted:

```sh
adb shell su -c id          # confirm you're root
tools/grant/ksulive list    # (pushed to the device) list current grants
```

`tools/grant/` has `ksulive` (live ioctl-based grants, no reboot) and `ksu_grant`
(writes the persistent allowlist at `/data/adb/ksu/.allowlist`).

## Known limitations (inherent to the method)

These come with the DirtyFrag-on-locked-bootloader approach — they're the price of not
unlocking the bootloader, and apply to the Exynos ports too:

- **Ephemeral** — reboot clears the module and any live changes; just re-run.
- **Foreground-only exploit** — don't background the app or touch the phone while it's
  patching (the carrier page cache is fragile mid-run). No overlapping runs.
- **`nopolicy=1` required** — init-time policy publish / kprobe text-patching hard-reset
  this firmware, so SELinux changes go through the ioctl path after load.
- **No Zygisk; no overlayfs near `/system`.**
- **Firmware-specific** — offsets, vermagic and the module target G998U1UESJHZB1
  exactly. Not drop-in for other builds.

## License

GPL-2.0 — inherited from diabl0w/DFRoot and KernelSU. See [`LICENSE`](LICENSE).
Prebuilt helper binaries (`ksud`, `busybox`, …) carry forward from the upstream S21 port
under their respective licenses.
