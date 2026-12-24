# Test plan — resume here when the phone is reconnected

Device: SM-G998U1 / p3q / Snapdragon 888 / Android 15 / kernel 5.4.274 HZB1.
Root is ephemeral (reboot wipes it). Keep a backup; each load can watchdog-reset.

## What's already working (shipped + public)
- **Stable shell root** (adb/laptop): `adb shell /data/adb/ksu/bin/su -c id` → uid=0.
  Flow: open DFRoot → Launch Root → Load KernelSU (minimal). Repo:
  github.com/HarshalR8/dfroot-s21-ultra-snapdragon

## Built offline this session (ready to test)
1. **CLI `dfroot`** → `~/Desktop/cliandroidroot/` — standalone exploit, no app
   (adb-only). Caveat: runs in the `shell` SELinux domain vs the app's
   `untrusted_app`; the exploit syscalls may behave differently — unverified.
2. **New kko with init-domain transition** (in `repo/app/src/main/assets/kko`,
   508K, vermagic matches). `transive_to_domain` now does the real
   `secctx_to_secid` → `u:r:init:s0` (was stubbed). This is what the manager
   needs (root process in init domain for the zygote transition).
3. **Manager dex fix** (`DexReadOnlyGuard`, compiles clean) — locks libsu's
   main.jar read-only before app_process64 (Android-15 writable-dex rule).
4. **`dfpol` / `dfkq`** SELinux tools (`repo/tools/selinux/`, static aarch64) —
   our kko's SET_SEPOLICY ioctl is drop-in compatible.

## PHASE 1 (safe, do first): init-domain shell root
A df.root APK with the new init-domain kko + MINIMAL load (no mrun) is built at
`repo/app/build/outputs/apk/release/dirtyfrag.apk`.
1. `adb install -r <that apk>`  (same debug signer, updates clean)
2. Open DFRoot → Launch Root → Load KernelSU.
3. `adb shell /data/adb/ksu/bin/su -c 'id'` → expect uid=0, and check the context:
   `adb shell /data/adb/ksu/bin/su -c 'id -Z'` — should now be `u:r:init:s0`
   (NOT the old permissive-carry). Watch stability ~2 min (reboot = regression).
If stable + init context → init-domain works; proceed to Phase 2.

## PHASE 2 (device-iterative): the manager — the long pole
This needs the device to iterate; it is NOT buildable blind. Chain:
1. **Manager signature coupling**: the kko hardcodes
   `KSU_EXPECTED_HASH=c371061b… SIZE=0x033b` (kurtulusakyuz's manager cert). Our
   rebuilt manager (with the dex fix) is signed with a different key, so the kko
   won't trust it. Fix: build the manager APK, compute its cert's size + sha256
   the way `kernel-ksu/manager/apk_sign.c` does, then rebuild the kko with
   `KSU_EXPECTED_SIZE`/`KSU_EXPECTED_HASH` set to those, then rebuild df.root APK.
   (Manager build needs a keystore via the `apksign` plugin: set KEYSTORE_FILE /
   KEYSTORE_PASSWORD / KEY_ALIAS / KEY_PASSWORD, e.g. point at the debug keystore
   ~/.android/debug.keystore, alias androiddebugkey, pass `android`.)
2. **Re-enable mrun**: flip `ExploitRunner.MINIMAL_LOAD_P3Q = false`.
3. **Load + open manager.** p3q honors permissive (unlike timschneeb's forced-
   enforcing kernel), so init-domain + permissive + the dex fix may carry the
   manager WITHOUT the 650-command policy grind. Test this first.
4. If denials still block it: with root loaded, apply SELinux batches via
   `repo/tools/selinux/dfpol <batch.bin> all`, building batches from `avc: denied`
   lines (format + the GXDH rule shapes are in `repo/tools/selinux/BRINGUP.md`).
   Iterate until libsu RootServerMain + KsuService bind (manager shows "Working").

## Quick reference
- Root test: `adb shell /data/adb/ksu/bin/su -c id`
- Context:   `adb shell /data/adb/ksu/bin/su -c 'id -Z'`
- Reboot reason after a reset: `adb bugreport x.zip` then grep `KP ` / `PANIC:`
- Manager was `pm disable-user`'d earlier; re-enable with
  `adb shell pm enable me.weishu.kernelsu` when testing Phase 2.
