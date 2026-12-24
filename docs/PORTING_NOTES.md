# DFRoot o1s → p3q port (S21 → S21 Ultra US)

Source repo: kurtulusakyuz/dfroot-s21 (`master`), targets **o1s / SM-G991B / Exynos 2100 / 5.4.242 HZC2**.
Target device: **p3q / SM-G998U1 / Snapdragon 888 / 5.4.274 HZB1** (Android 15).
Kernel source: `/home/harshal/samsung-kernel` (5.4.274, has `security/samsung/defex_lsm`).
Running config pulled from device: `/home/harshal/samsung-kernel/running-config`.

## The crash we are fixing
```
Oops PC: ksu_samsung_defex_sync_current+0x60 [kernelsu]
  → escape_to_root_for_init → kernelsu_init
Unable to handle kernel paging request at 0x5be64897  (base 0x5be64883 + 0x14)
```
`sync_current()` calls `ksu_b_get_task_creds()` → resolved kernel `get_task_creds()`,
then `ksu_b_set_task_creds()`. Faulting addr is non-canonical (userspace-range) →
the DEFEX/KDP credential structures the o1s build assumes do not match p3q.

## Verdict: PORTABLE (same kernel family, same API names), 3 areas to rework

### 1. KDP credential struct — struct layout differs (HIGH, this is the crash)
p3q `include/linux/cred.h` with `CONFIG_FASTUH_KDP=y`:
```c
struct cred_kdp { struct cred cred; atomic_t *use_cnt;
                  struct task_struct *bp_task; void *bp_pgd;
                  unsigned long long type; };   // <-- trailing `type`, o1s has no equiv
```
- Repo `compat/samsung_kdp.c` models the cred tail without `type` and defines its own
  `SAMSUNG_KDP_COPY_CREDS=0`. Kernel uses `CMD_COPY_CREDS=0 / CMD_COMMIT_CREDS=1 /
  CMD_OVRD_CREDS=2` (`include/linux/kdp.h`). Value 0 lines up, but the commit sequence
  and the `use_cnt`/`bp_task`/`bp_pgd`/`type` init must match `kernel/cred.c`
  `prepare_ro_creds()` usage exactly or FASTUH rejects the write → panic.
- Creds live in the RO jar `cred_jar_ro`; direct `rcu_assign_pointer(target->cred,...)`
  is hypervisor-validated via `bp_task` backref. Mirror kernel/cred.c:430/555/663.
- `kdp_assign_pgd()` and `prepare_ro_creds()` both present on p3q. ✓

### 2. DEFEX cred-flags path (MEDIUM)
`get_task_creds`/`set_task_creds` exist with identical signature
(`security/samsung/defex_lsm/catch_engine/defex_ht.c:217/249`), gated by
`DEFEX_PED_ENABLE` (else stubs at :377+). They walk `proc_cred_data` / `id_set`
(PED hashtable), not a flat per-task field. The o1s compat must read these p3q
structures; re-point `samsung_defex.c` cred-flag handling at the p3q layout.
`CONFIG_SECURITY_DEFEX=y`, `DEFEX_KERNEL_ONLY` off, `DEFEX_USER` off.

### 3. Build / vermagic (HIGH — blocks loading even when code is correct)
- `CONFIG_MODVERSIONS=y`, `CONFIG_MODULE_SIG` off, `MODULE_FORCE_LOAD` off,
  `CONFIG_LOCALVERSION="-qgki"`. Target vermagic:
  `5.4.274-qgki-30957850-abG998U1UESJHZB1 SMP preempt mod_unload modversions aarch64`.
  (The dump's `df_self: no symbol version for module_layout` is exactly this mismatch.)
- defconfig present: `arch/arm64/configs/vendor/p3q_usa_singlew_defconfig`.
- `CONFIG_CFI_CLANG=y`, `CFI_PERMISSIVE` **not** set → every hook must stay `__nocfi`
  / tracepoint+task_work, no text patching (repo already does this for o1s; keep it).

## BLOCKER before any APK can be built
Kernel module must be compiled with the **matching AOSP Clang** (dump shows
`clang 11.0.2 / r383902b1`). Not on disk yet. `ANDROID_HOME` unset; SDK at
`/home/harshal/Android/Sdk`. Need either that clang prebuilt or a confirmed-compatible NDK.

## What only the user can do
- Flash/recovery path known + full backup BEFORE testing (each bad load = kernel panic).
- Run each candidate, capture `dmesg`/last-kmsg, report back. We iterate.
- Open question, separate from the module: whether the DirtyFrag prebuilt even lands
  on 5.4.274 Snapdragon (the exploit stage is kernel-keyed too).

## End goal
Buildable `dirtyfrag.apk` + KernelSU manager for p3q, published as a GitHub fork.

---

## Status update (toolchains ready)

**UI (done, df.root app):**
- Title → "DFRoot for S21 Ultra  (Snapdragon · G998U1 HZB1)" (layout + MainActivity runtime).
- Theme → forced-dark OLED: `#000000` background/status/nav bar, blue accent `#4C8DFF`,
  cards `#0D1117` (values/themes.xml + values-night/themes.xml + colors.xml).
- Remaining "S21/o1s" strings are code comments only, not visible UI.

**Toolchains (done, in `toolchains/`, outside repo/ so the fork stays clean):**
- `clang-r383902/` — AOSP clang **11.0.2 r383902b1**, verified `--version` == device kernel banner.
- `aarch64-gcc-4.9/`, `arm-gcc-4.9/` — binutils only (expected; build uses CC=clang LLVM=1).
- All from branch `android11-d2-release` (only branch still carrying r383902b1 + these GCCs).

**Crash finding refined:** KDP cred *commit* is delegated to the kernel's own
`prepare_ro_creds` (`drivers/fastuh/kdp.c:247`), so that path is fine. The panic is in the
**DEFEX cred-flags sync** (`ksu_b_get/set_task_creds` → kernel `get_task_creds`,
`defex_lsm/catch_engine/defex_ht.c`) — either wrong symbol resolution or the p3q PED
`proc_cred_data` layout. This is the first thing to validate on a test load (read resolved
addresses from dmesg).

## Next: first p3q build
1. Configure kernel tree with `p3q_usa_singlew_defconfig`, run `modules_prepare`
   (may need host `bison`/`flex`/`libssl-dev`).
2. Build `kernel-ksu/` as external module with:
   `CC=clang LLVM=1 LLVM_IAS=1`, `CROSS_COMPILE=aarch64-linux-android-`,
   `LOCALVERSION=-qgki-30957850-abG998U1UESJHZB1` (match device vermagic exactly).
3. First build surfaces the concrete compile-time deltas; then device test loop.

---

## First build RESULT (success — baseline)

`kernelsu.ko` builds **clean, zero errors**, against the p3q kernel.
- **vermagic EXACT match:** `5.4.274-qgki-30957850-abG998U1UESJHZB1 SMP preempt mod_unload modversions aarch64`
  (the o1s prebuilt mismatched here → its `no symbol version for module_layout`; ours matches).
- Stripped size: ~517 KB.
- Why it compiled clean: o1s assumptions are **runtime** (hardcoded offsets, symbol
  resolution, DEFEX/KDP call sequence), not compile-time. The source picks up p3q's own
  `struct cred_kdp` (+`type`) from the kernel headers automatically.

### Build recipe (reproducible)
1. `make O=out/p3q ARCH=arm64 LLVM=1 LLVM_IAS=1 CROSS_COMPILE=aarch64-linux-android- \
   CLANG_TRIPLE=aarch64-linux-gnu- LOCALVERSION=-30957850-abG998U1UESJHZB1 vendor/p3q_usa_singlew_defconfig`
2. `make ... modules_prepare`
3. Place generated `security/selinux/{flask.h,av_permissions.h}` into `out/p3q/security/selinux/`
   (genheaders not run by modules_prepare).
4. `make ... M=repo/kernel-ksu src=repo/kernel-ksu CONFIG_KSU=m CONFIG_KSU_S21_54=y \
   CONFIG_KSU_SAMSUNG_KDP=y CONFIG_KSU_SAMSUNG_RKP=y CONFIG_KSU_SAMSUNG_DEFEX=y \
   CONFIG_KSU_SAMSUNG_NO_PATCH_TEXT=y KSU_VERSION=32601 modules`
   (scripted in `build-env.sh` + `run_compile.sh`.)

### IMPORTANT — this baseline is NOT yet a fix
It carries the **same o1s runtime DEFEX cred-sync logic that panicked**
(`ksu_samsung_defex_sync_current`). Correct vermagic alone does not fix that path.
Loading this as-is will very likely panic the same way. Next step is the DEFEX cred-sync
runtime rework (make it p3q-safe / guarded), which is where on-device dmesg iteration begins.
Module.symvers was absent → modversions CRCs are 0 (same tolerated class as df_self); a
load-time risk to watch, not a blocker.

---

## DEFEX rework + first testable module (done)

Root-cause refinement: device log shows `resolver ready (76/76 symbols)`, so symbols DID
resolve. The o1s prebuilt's panic was a **struct-layout mismatch** — compiled against a
different kernel config, it read `current->cred` at the wrong `task_struct` offset →
garbage ptr `0x5be64883` → fault in `ksu_samsung_defex_sync_current`. A native p3q build
reads the right offset, which should fix it at the root.

Change made (`compat/samsung_defex.c`): fail-safe guard in `ksu_samsung_defex_sync_current` —
skip (warn) instead of fault if the DEFEX cred helpers are unresolved or `current_cred()`
is not a kernel pointer. Safety net, not the primary fix (the rebuild is).

Built: `repo/kernel-ksu/kernelsu.ko` (518 KB, vermagic exact), wired into
`repo/app/src/main/assets/kko` (o1s original kept as `kko.o1s.bak`). insmod params unchanged:
`nokprobe=1 allow_shell=1 nopolicy=1 dpolicy_inject=1`.

### Still gating an on-device test
The module is loaded *after* the DirtyFrag exploit gets root. Whether the exploit prebuilt
lands on p3q 5.4.274 Snapdragon is unverified and separate from the module. That is the next
unknown before a real load. Backup + Odin/recovery path must be ready before testing.

---

## ON-DEVICE TEST RESULT — ROOT WORKS ✅ (2026-12-24)

Flow: Launch Root → Load KernelSU on the live S21 Ultra (SM-G998U1, 5.4.274 HZB1).

- **DirtyFrag exploit landed on p3q** (was the big unknown): patched libstagefright_flacdec.so
  + libc++.so, `insmod exit 0`, sud daemon serving, `***SUCCESS***`.
- **p3q kernelsu.ko loaded with NO kernel panic** — the DEFEX crash is fixed.
  `kernelsu 319488 0 - Live (O)` in /proc/modules; mrun mounts + services ran.
- **Root confirmed:** `/data/adb/ksu/bin/su -c id` AND `su -c id` → `uid=0(root) gid=0(root)`.
- SELinux: Permissive. Manager reads kernel/device correctly
  (5.4.274…G998U1UESJHZB1, "Samsung Galaxy S21 Ultra 5G").

### Remaining issue (userspace manager, NOT the kernel port)
Manager UI shows "Not installed" / "Jailbreak failed". Cause: the manager's root
bootstrap crashes —
`SecurityException: Writable dex file '/data/user_de/0/me.weishu.kernelsu/cache/main.jar'
is not allowed` → `magica bootstrap child failed, status=31`
(`Java_..._forkDontCareAndExecKsud`). This is the Android-15 ART writable-dex block, the
same abort present in the ORIGINAL crash dump (tombstones 25/26) — pre-existing, independent
of the kernel module. su already works without the manager UI; fixing this restores the
manager's status display + per-app grant UI. Likely fix: load main.jar from a read-only
path / chmod it RO before dlopen-exec in ksud/magica.

---

## STABLE SHELL ROOT — achieved on p3q ✅ (2026-12-24)

Hypothesis confirmed: the earlier watchdog reset was in the **heavy post-load flow**
(`mrun` apex/zygote injection + the manager crash-loop), NOT basic shell root.

Fix: `ExploitRunner.MINIMAL_LOAD_P3Q = true` — Load KernelSU now stops after
`insmod` + userland deploy + `su` self-test, skipping `mrun mounts/services`; the
KernelSU manager (`me.weishu.kernelsu`) is `pm disable-user` to stop its crash-loop.

Verified STABLE (no reset) while running root commands that previously preceded the reset:
- `su -c id` → `uid=0(root)`, `whoami` → root, `getenforce` → Permissive.
- `cat /proc/version` as root → full p3q banner.
- uptime climbed continuously (1262s → 1392s+) under repeated root use; no panic/DEBUG.

Status: **working, stable SHELL root** (su via adb / terminal / app) on SM-G998U1 p3q,
Android 15, kernel 5.4.274 HZB1. Ephemeral (reboot wipes it; re-run exploit).

### Still open (separate from shell root)
- Manager per-app grant UI: needs the Android-15 writable-dex fix + init-domain SELinux
  policy (timschneeb's libsu/pol_all model, regenerated for A15). Deferred.
- The exact in-kernel reset trigger inside mrun/manager flow isn't pinned (avoided, not fixed).

---

## MANAGER WORKING on p3q ✅ (2026-12-24, biggest milestone)

KernelSU manager shows **"Working <LKM> [Jailbreak mode]"** (green check) on
SM-G998U1 / p3q / Android 15. Home tab fully populated (kernel/device/SELinux).
Stable (no reset through load + mrun + manager launch).

### The recipe that worked — NO 650-command policy grind needed
p3q honors `permissive` (unlike timschneeb's forced-enforcing GXDH), so init-domain
+ permissive carried the manager without hand-building SELinux batches:
1. **init-domain kko**: un-stub `transive_to_domain` (real `secctx_to_secid` ->
   u:r:init:s0; removed the backwards-`secid_to_secctx` duplicate). Stable — writing
   the FASTUH cred security struct does NOT reset p3q. Root ends in
   `sec_system_init_shell` (init -> shell_exec transition); fine under permissive.
2. **Manager signature rehash**: kko hardcodes KSU_EXPECTED_HASH. Rebuilt it with the
   debug cert: `KSU_EXPECTED_SIZE=0x2e8`,
   `KSU_EXPECTED_HASH=34b59364181283d4e00021b6b11e96f464de6bd7fab39e5bc51825cd608de255`
   (= sha256 of ~/.android/debug.keystore cert, matches apksigner digest). Then the
   manager, built + signed with that same debug key, is trusted.
3. **Manager dex fix** (`DexReadOnlyGuard`) compiled in; `D/DexGuard: watching ...`
   confirmed, no writable-dex crash.
4. **mrun ran stable** (manual `mrun.sh mounts/services`) — was the reset suspect,
   fine with init-domain. Created the `/system_ext/bin/su` + `/system/system_ext/bin/su`
   mirrors; `su -c id` via PATH -> uid=0.
5. Build the manager APK: `./gradlew :app:assembleRelease -PKEYSTORE_FILE=~/.android/debug.keystore
   -PKEYSTORE_PASSWORD=android -PKEY_ALIAS=androiddebugkey -PKEY_PASSWORD=android`.

### Remaining rough edges (not blockers for "Working")
- **Superuser tab spins** (app list never loads): the libsu `RootService`/RootServerMain
  root process is NOT spawning (no `app_process64`/`RootServerMain` in any log) — so
  per-app grant UI isn't functional yet. The home "Working" comes from the kko ioctl,
  not the root service. Likely libsu's root-shell path from the manager's untrusted_app
  context, or the magica path. Next thing to chase.
- Cosmetic: red "Manager version (30001) vs driver (32601) mismatch" banner — fix by
  setting the manager versionCode to 32601.
- DexGuard watches `/data/user/0/.../cache` (CE); libsu may use `user_de` — verify path.

---

## Superuser bind — root-caused (2026-12-25), two bugs deep

Chased the per-app-grant hang to the end. Two distinct bugs:

**Bug 1 (FIXED): my DexGuard proactive-lock → EACCES.**
`DexReadOnlyGuard` was locking main.jar 0444 *proactively* at startup, so libsu's
*write* of a fresh main.jar failed `EACCES` -> SuperUserViewModel FileNotFoundException
-> root service never launched -> main thread hung on splash. Fix: don't lock
proactively; `clearStale()` (delete stale main.jar) on startup, and only the
FileObserver locks RO *after* each write. After this, `RootServerMain` actually runs.

**Bug 2 (OPEN): IPackageManager null → RootServerMain System.exit(1).**
```
NPE: IPackageManager.getApplicationInfo on null  (ContextImpl.createPackageContextAsUser)
 -> RootServerMain.<init> -> System.exit status 1
```
The root process (domain `sec_system_init_shell`, uid 0) cannot get the `package`
service from `servicemanager`. servicemanager hard-denies service-find by SID even
under (real) permissive. NOT the fake-status (that's only served to uid>=10000).

This is timschneeb's exact "IPackageManager null". Their fix: root process in **init**
domain (stock policy lets init find services) via a SELinux `shelltrans` type-transition
override (init+shell_exec->init) + pol_svcfix.

### Why we can't just apply their fix
Our kko build has **syscall hooks disabled** ("dispatcher unavailable at slot 42"), so
the magic-reboot -> GRANT_ROOT -> driver-fd path is dead (dfkq/dfpol magic returns
EPERM). No driver fd => no `SET_SEPOLICY` => can't apply SELinux batches from a helper.

### Options to finish Bug 2
1. **kko-side domain force**: make the granted root process stay in `init` on exec
   (the shell currently transitions init+shell_exec->sec_system_init_shell). exec_sid is
   per-exec so it won't simply propagate two execs deep (su->sh->app_process64); needs a
   real approach (e.g. force the domain in the bprm/commit path, or hook the transition).
2. **Re-enable a driver-fd path** for the manager (it already talks to the kko for
   GET_INFO/features — route SET_SEPOLICY through that) and apply a p3q-regenerated
   `pol_shelltrans`/`pol_svcfix` batch via the manager.
Either is a real chunk of work. Manager core ("Working") is already committed.
