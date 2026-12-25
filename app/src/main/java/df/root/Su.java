package df.root;

/**
 * In-app bridge to the running KernelSU module's control fd.
 *
 * df.root is the crowned manager, so the kernel auto-installs a control fd
 * (anon_inode:[ksu_driver]) into this process; these natives find it and issue
 * the grant/list ioctls. Grants are live (no reboot, no app restart).
 *
 * All methods must be called from df.root's own process (the manager uid), not
 * from a root shell -- an exec'd helper would be re-elevated to uid 0 and lose
 * the manager identity that SET_APP_PROFILE requires.
 */
public final class Su {
    static { System.loadLibrary("exp"); }

    private Su() {}

    /** @return the KSU control fd in this process, or -1 if not present. */
    public static native int nativeKsuFd();

    /** ioctl SET_APP_PROFILE. @return 0 on success, negative on error. */
    public static native int nativeSet(int fd, int uid, String pkg, boolean allow);

    /** @return array of currently allow-listed uids, or null on error. */
    public static native int[] nativeAllowed(int fd);

    // ---- convenience wrappers ----

    public static boolean available() {
        try { return nativeKsuFd() >= 0; } catch (Throwable t) { return false; }
    }

    public static boolean grant(int uid, String pkg, boolean allow) {
        int fd = nativeKsuFd();
        if (fd < 0) return false;
        return nativeSet(fd, uid, pkg, allow) == 0;
    }

    public static java.util.Set<Integer> allowedUids() {
        java.util.HashSet<Integer> s = new java.util.HashSet<>();
        int fd = nativeKsuFd();
        if (fd < 0) return s;
        int[] uids = nativeAllowed(fd);
        if (uids != null) for (int u : uids) s.add(u);
        return s;
    }
}
