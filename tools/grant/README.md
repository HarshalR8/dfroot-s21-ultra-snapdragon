# ksu_grant — CLI per-app root grant

The manager's Superuser UI can't grant root yet (root-service bind hang), so grant from
here instead. `ksu_grant` edits the kko allowlist file `/data/adb/ksu/.allowlist`; the
module reads it **at load**, so a grant applies after the next reboot + exploit run (the
file persists across reboots).

```
ksu_grant list              # show current grants
ksu_grant add <uid> [pkg]   # grant an app full root
ksu_grant rm  <uid>         # revoke
```

Find a UID with `dumpsys package <pkg> | grep userId=`. Once the module loads the grant,
the app gets real `uid=0` through any `su` path (`PATH` lookup, `/system_ext/bin/su`, or
`/system/bin/su`).

### Why `selinux_domain` is set

`profile_valid()` in the kernel rejects any `allow_su` entry whose `selinux_domain` is
empty — even with `use_default` — but the rejection happens *after* the load loop logs
`load_allow_uid … allow: 1`, so a bad entry looks loaded but silently never grants.
`ksu_grant` writes `u:r:init:s0`; the grant itself uses the global `ksu_cred`, so the
value only has to pass validation.

## Build

Static aarch64, against the kko's own `app_profile.h` (copied here, so the
`struct app_profile` layout matches the module byte-for-byte):

```sh
CC=<NDK>/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android35-clang
$CC -static -O2 -o ksu_grant ksu_grant.c
```

`runas.c` is a test helper: run as root, it drops to a given UID and execs a command —
used to verify a grant without needing the target app (`runas 10078 /system_ext/bin/su -c id`).
