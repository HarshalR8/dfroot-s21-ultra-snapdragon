package df.root;

import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.view.Menu;
import android.view.MenuItem;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;
import android.view.View;
import android.view.WindowManager;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import df.root.databinding.ActivityMainBinding;

import java.io.File;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity implements IReporter {

    private static final String TAG = "dfroot";

    private ActivityMainBinding binding;
    private final Handler mMain = new Handler(Looper.getMainLooper());
    private final Executor mExec = Executors.newSingleThreadExecutor();
    private final Executor mCmd = Executors.newSingleThreadExecutor();
    // KURAL bekcisi: load sadece pencere acikken (panic/Odin korumasi).
    public static volatile boolean foreground = false;
    private PowerManager.WakeLock mBootWl;

    @Override
    public void report(String msg) {
        Log.i(TAG, msg.trim());
        mMain.post(() -> {
            binding.outputView.append(msg);
            binding.outputScroll.post(() -> binding.outputScroll.fullScroll(View.FOCUS_DOWN));
        });
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.main_menu, menu);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == R.id.action_superuser) {
            startActivity(new Intent(this, SuperuserActivity.class));
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override
    protected void onResume() {
        super.onResume();
        foreground = true;
    }

    @Override
    protected void onPause() {
        foreground = false;
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (mBootWl != null) {
            try { mBootWl.release(); } catch (Exception ignored) {}
            mBootWl = null;
        }
        super.onDestroy();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        setSupportActionBar(binding.toolbar);
        // Baslik koddan (layout onbelleklerine karsi garanti):
        // "DFRoot for S21" + baz firmware kucuk puntoyla.
        if (getSupportActionBar() != null) {
            android.text.SpannableStringBuilder sb =
                    new android.text.SpannableStringBuilder("DFRoot for S21 Ultra  ");
            int start = sb.length();
            sb.append("(Snapdragon · G998U1 HZB1)");
            sb.setSpan(new android.text.style.RelativeSizeSpan(0.6f),
                    start, sb.length(),
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.ITALIC),
                    start, sb.length(),
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            getSupportActionBar().setTitle(sb);
            getSupportActionBar().setSubtitle("(@diabl0w github/xda)");
        }

        // o1s: same-boot reruns allowed (worker unlinks stale
        // markers at start and re-arms atomically). Never gate on /dev/df.
        binding.btnRun.setEnabled(true);

        // Tek dugme: exploit + load tek tikla (basari olunca load otomatik).
        binding.btnRun.setOnClickListener(v -> {
            binding.btnRun.setEnabled(false);
            binding.outputView.setText("");
            boolean softReboot = binding.switchManualSoftReboot.isChecked();
            mExec.execute(() -> runExploitAndLoad(softReboot));
        });

        // "Run as root": artik KernelSU su uzerinden (kalici, stabil yol).
        // Eski sud daemon'u pencere kapandiktan sonra cihazi dusuruyordu.
        binding.btnShell.setOnClickListener(v -> {
            String cmd = binding.shellInput.getText().toString().trim();
            if (cmd.isEmpty()) return;
            mCmd.execute(() -> ExploitRunner.rootShell(this, cmd));
        });

        ComponentName bootReceiver = new ComponentName(this, BootReceiver.class);
        int state = getPackageManager().getComponentEnabledSetting(bootReceiver);
        boolean bootEnabled = state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED;
        binding.switchBootStart.setChecked(bootEnabled);
        binding.switchBootStart.setOnCheckedChangeListener((btn, checked) -> {
            getPackageManager().setComponentEnabledSetting(bootReceiver,
                checked ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                        : PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP);
            binding.switchAutoSoftReboot.setEnabled(checked);
        });

        boolean autoSoftReboot = createDeviceProtectedStorageContext()
                .getSharedPreferences("dfroot", MODE_PRIVATE)
                .getBoolean("auto_soft_reboot", true);
        binding.switchAutoSoftReboot.setChecked(autoSoftReboot);
        binding.switchAutoSoftReboot.setEnabled(bootEnabled);
        binding.switchAutoSoftReboot.setOnCheckedChangeListener((btn, checked) ->
            createDeviceProtectedStorageContext()
                .getSharedPreferences("dfroot", MODE_PRIVATE)
                .edit().putBoolean("auto_soft_reboot", checked).apply());

        // Keep-awake (kernel wakelock via /sys/power/wake_lock): default ON.
        // Prevents the deep-idle/charger-disconnect power-collapse reset that
        // reboots this p3q when locked+unplugged. Toggling applies live if root
        // is already loaded (su present); otherwise it takes effect on next Load.
        boolean keepAwakePref = createDeviceProtectedStorageContext()
                .getSharedPreferences("dfroot", MODE_PRIVATE)
                .getBoolean("keep_awake", true);
        binding.switchKeepAwake.setChecked(keepAwakePref);
        binding.switchKeepAwake.setOnCheckedChangeListener((btn, checked) -> {
            createDeviceProtectedStorageContext()
                .getSharedPreferences("dfroot", MODE_PRIVATE)
                .edit().putBoolean("keep_awake", checked).apply();
            if (new File("/system_ext/bin/su").exists())
                mCmd.execute(() -> ExploitRunner.keepAwake(this, checked));
        });

        // Bildirim izni (Android 13+): boot bildirimi icin sart.
        // Manuel acilista istenir (boot'ta sorulamaz).
        if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(
                    new String[]{ android.Manifest.permission.POST_NOTIFICATIONS }, 0xB00);
        }

        // Boot zinciri: bildirimden/otomatik gelen activity pencereyi acik
        // tutar, exploit+load'u kendisi kosar. Arka planda ASLA load yok.
        if (getIntent() != null && getIntent().getBooleanExtra(BootReceiver.EXTRA_AUTOBOOT, false)) {
            if (Build.VERSION.SDK_INT >= 27) {
                setShowWhenLocked(true);
                setTurnScreenOn(true);
            }
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            mBootWl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "dfroot:autoboot");
            mBootWl.acquire(10 * 60 * 1000L);
            report("=== autoboot: window open, starting ===\n");
            binding.btnRun.setEnabled(false);
            binding.outputView.setText("");
            boolean softReboot = createDeviceProtectedStorageContext()
                    .getSharedPreferences("dfroot", MODE_PRIVATE)
                    .getBoolean("auto_soft_reboot", true);
            mExec.execute(() -> runExploitAuto(softReboot));
        }
    }

    private void runExploitAuto(boolean softReboot) {
        // Manuel akisla ayni paralellik: exploit (300sn pencere
        // beklemeli) arka planda kosarken /dev/df gorunur gorunmez
        // load yapilir. fastMode serve'i kapatir, o yuzde false.
        final int[] rcBox = new int[]{ -1 };
        Thread exploit = new Thread(() -> {
            try {
                rcBox[0] = ExploitRunner.run(this, this, softReboot, false);
            } catch (Exception e) {
                Log.e(TAG, "autoboot exploit exception", e);
                report("\nautoboot exploit exception: " + e + "\n");
            } finally {
                mMain.post(() -> binding.btnRun.setEnabled(true));
            }
        }, "dfroot-auto-exploit");
        exploit.start();
        // onCreate onResume'dan once kosar; once pencerenin
        // gercekten one cikmasini bekle (yoksa bekci doner).
        for (int i = 0; i < 30 && !foreground; i++) {
            try { Thread.sleep(1000); } catch (InterruptedException ie) { break; }
        }
        boolean ready = false;
        for (int i = 0; i < 180 && foreground; i++) {
            if (new java.io.File("/dev/df").exists()) { ready = true; break; }
            try { Thread.sleep(1000); } catch (InterruptedException ie) { break; }
        }
        if (!ready) {
            report("autoboot: exploit FAILED (no /dev/df in 180s, rc=" + rcBox[0] + ")\n");
            mMain.post(() ->
                Toast.makeText(this, "Autoboot: exploit failed", Toast.LENGTH_LONG).show());
            return;
        }
        if (!foreground) {
            report("autoboot: window closed mid-run, LOAD ABORTED (panic guard)\n");
            return;
        }
        // SUCCESS sonrasi 2sn: auto-ladder probe donsun, sonra load.
        try { Thread.sleep(2000); } catch (InterruptedException ie) { return; }
        if (!foreground) {
            report("autoboot: window closed during settle, LOAD ABORTED (panic guard)\n");
            return;
        }
        report("autoboot: exploit ok, loading KernelSU (window open)\n");
        try {
            ExploitRunner.loadKsu(this, this);
            boolean ka = createDeviceProtectedStorageContext()
                    .getSharedPreferences("dfroot", MODE_PRIVATE)
                    .getBoolean("keep_awake", true);
            if (ka) ExploitRunner.keepAwake(this, true);
            report("autoboot: DONE\n");
            BootReceiver.cancelBootNotification(this);
        } catch (Exception e) {
            report("autoboot loadKsu FAILED: " + e + "\n");
        } finally {
            mMain.post(() -> binding.btnRun.setEnabled(true));
        }
    }

    /* One-click root: run the exploit on its own thread (nativeRunAll BLOCKS,
     * holding the shell window open until loadKsu's nativeCloseWindow), and
     * once /dev/df appears load the root engine (insmod kko + mrun mounts +
     * pin). Mirrors the proven autoboot sequencing. No separate Load button. */
    private void runExploitAndLoad(boolean softReboot) {
        final int[] rcBox = new int[]{ -1 };
        Thread exploit = new Thread(() -> {
            try {
                rcBox[0] = ExploitRunner.run(this, this, softReboot, false);
            } catch (Exception e) {
                Log.e(TAG, "exploit exception", e);
                report("\nexploit exception: " + e + "\n");
            }
        }, "dfroot-exploit");
        exploit.start();
        try {
            // pencere one ciksin (onResume foreground=true yapar)
            for (int i = 0; i < 30 && !foreground; i++) Thread.sleep(1000);
            // /dev/df = basari isareti; pencere acikken bekle
            boolean ready = false;
            for (int i = 0; i < 180 && foreground; i++) {
                if (new java.io.File("/dev/df").exists()) { ready = true; break; }
                Thread.sleep(1000);
            }
            String sudrc = ExploitRunner.readSudrc();
            if (sudrc != null) report("sudrc(exec errno): " + sudrc + "\n");
            if (!ready) {
                report("\nDFRoot FAILED (no /dev/df in 180s, rc=" + rcBox[0] + ")\n");
                mMain.post(() -> Toast.makeText(this, "DFRoot FAILED", Toast.LENGTH_LONG).show());
                return;
            }
            if (!foreground) {
                report("\nwindow closed, LOAD ABORTED (panic guard)\n");
                return;
            }
            Thread.sleep(2000); // auto-ladder probe settle
            if (!foreground) {
                report("\nwindow closed during settle, LOAD ABORTED\n");
                return;
            }
            report("\n=== exploit ok, loading root engine ===\n");
            ExploitRunner.loadKsu(this, this); // nativeCloseWindow unblocks exploit
            boolean keepAwake = createDeviceProtectedStorageContext()
                    .getSharedPreferences("dfroot", MODE_PRIVATE)
                    .getBoolean("keep_awake", true);
            if (keepAwake) ExploitRunner.keepAwake(this, true);
            report("\n*** ROOT READY ***\n");
            mMain.post(() -> Toast.makeText(this, "Root ready", Toast.LENGTH_LONG).show());
        } catch (InterruptedException ie) {
            report("\ninterrupted\n");
        } catch (Exception e) {
            Log.e(TAG, "load exception", e);
            report("\nexception: " + e + "\n");
        } finally {
            mMain.post(() -> binding.btnRun.setEnabled(true));
        }
    }
}
