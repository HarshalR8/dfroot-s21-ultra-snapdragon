# p3q manager / SELinux bring-up plan

Goal: on-device KernelSU (manager UI + per-app root), on top of the already-working
stable shell root, for SM-G998U1 / p3q / Android 15 / kernel 5.4.274 HZB1.

## Foundation (done, offline)
- **Apply tool `dfpol`** (static aarch64, built) — sends a binary SELinux batch to the
  kko via `KSU_IOCTL_SET_SEPOLICY`. Our kko exposes the IDENTICAL ioctl + batch struct
  as timschneeb's GXDH kko, so this is drop-in. Usage (after root is loaded):
  `adb push dfpol /data/local/tmp/ && adb shell /data/local/tmp/dfpol <batch.bin> all`
- **`dfkq`** (built) — query kko info (version, manager appid, feature support, safemode).
- **`gen_pol_fix.py`, `gen_pol_svcfix.py`** — batch generators (templates from GXDH; the
  rule *contents* must be regenerated for p3q/A15 policy types).
- **Writable-dex fix** — `DexReadOnlyGuard` in the manager (compiles clean); locks libsu's
  main.jar read-only before app_process64 loads it (Android-15 rule). Needs on-device
  validation in the full flow.

## The long pole (device-iterative, not yet started)
1. **init-domain root**: un-stub `transive_to_domain` in `kernel-ksu/selinux/selinux.c`
   (adopt the real `secctx_to_secid` -> init SID path; KERNEL_SU_CONTEXT = u:r:init:s0),
   and set `KSU_DEFAULT_SELINUX_DOMAIN = u:r:init:s0` in `policy/allowlist.c`. Rebuild kko.
2. **Full load stability**: re-enable mrun (flip `MINIMAL_LOAD_P3Q=false`) and find what in
   it tripped the watchdog reset on p3q; keep `nopolicy=1` (init-time policy publish
   hard-resets Samsung kernels — confirmed by timschneeb).
3. **Policy denial-hunt (the grind)**: with the manager running, collect `avc: denied`
   from dmesg/logcat, translate to NORMAL_PERM/TYPE_TRANSITION/etc. batch commands
   (see timschneeb's 650-command pol_all for the shape: init<->adbd/shell fd/fifo/unix,
   init shell_exec->init transition + entrypoint, zygote app_data_file + binder +
   service_manager find + apk_data_file, untrusted_app<->zygote binder). Apply via dfpol,
   iterate until libsu RootServerMain + KsuService bind. Each cycle risks a reset -> backup.
4. **Validate the dex fix** in that flow (DexReadOnlyGuard races the libsu write; if it
   loses on cold bind, add write-once->lock->retry around RootService.bind).

## Batch command format (handle_sepolicy)
`struct { u32 cmd; u32 subcmd; }` + argc strings `[u32 len][bytes][NUL]` (len 0 = ALL).
cmd: 1=NORMAL_PERM(4) 2=XPERM(5) 3=TYPE_STATE(1) 4=TYPE(2) 5=TYPE_ATTR(2) 6=ATTR(1)
7=TYPE_TRANSITION(5) 8=TYPE_CHANGE(4) 9=GENFSCON(3). NORMAL_PERM subcmd 1=allow 2=deny
3=auditallow 4=dontaudit.
