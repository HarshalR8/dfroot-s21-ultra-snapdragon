package df.root;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.materialswitch.MaterialSwitch;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Superuser list: every app with a toggle to grant/revoke root, applied LIVE
 * through the KernelSU control fd (df.root is the crowned manager). No reboot,
 * no app restart.
 */
public class SuperuserActivity extends AppCompatActivity {

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final List<AppRow> rows = new ArrayList<>();
    private Adapter adapter;
    private TextView empty;

    static final class AppRow {
        CharSequence label;
        String pkg;
        int uid;
        Drawable icon;
        boolean allowed;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_superuser);
        MaterialToolbar tb = findViewById(R.id.suToolbar);
        setSupportActionBar(tb);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setTitle("Superuser");
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }
        tb.setNavigationOnClickListener(v -> finish());
        empty = findViewById(R.id.suEmpty);
        ListView list = findViewById(R.id.suList);
        adapter = new Adapter();
        list.setAdapter(adapter);
        load();
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }

    private void setEmpty(final String msg) {
        main.post(() -> {
            if (msg == null) {
                empty.setVisibility(View.GONE);
            } else {
                empty.setText(msg);
                empty.setVisibility(View.VISIBLE);
            }
        });
    }

    private void load() {
        setEmpty("Loading…");
        io.execute(() -> {
            if (!Su.available()) {
                setEmpty("KernelSU control fd not available.\n"
                        + "Open after Launch Root → Load so df.root is the active manager.");
                return;
            }
            Set<Integer> allowed = Su.allowedUids();
            PackageManager pm = getPackageManager();
            List<ApplicationInfo> apps = pm.getInstalledApplications(0);
            final List<AppRow> out = new ArrayList<>();
            for (ApplicationInfo ai : apps) {
                if (ai.uid < 10000) continue; // skip system/privileged uids
                AppRow r = new AppRow();
                r.pkg = ai.packageName;
                r.uid = ai.uid;
                r.label = pm.getApplicationLabel(ai);
                try { r.icon = pm.getApplicationIcon(ai); } catch (Throwable ignored) {}
                r.allowed = allowed.contains(ai.uid);
                out.add(r);
            }
            final Collator col = Collator.getInstance();
            Collections.sort(out, (a, b) -> {
                if (a.allowed != b.allowed) return a.allowed ? -1 : 1; // granted first
                return col.compare(a.label.toString(), b.label.toString());
            });
            main.post(() -> {
                rows.clear();
                rows.addAll(out);
                adapter.notifyDataSetChanged();
                setEmpty(out.isEmpty() ? "No apps found." : null);
            });
        });
    }

    private void toggle(final AppRow r, final boolean grant, final MaterialSwitch sw) {
        sw.setEnabled(false);
        io.execute(() -> {
            final boolean ok = Su.grant(r.uid, r.pkg, grant);
            main.post(() -> {
                sw.setEnabled(true);
                if (ok) {
                    r.allowed = grant;
                    Toast.makeText(this,
                            (grant ? "Granted root: " : "Revoked root: ") + r.label,
                            Toast.LENGTH_SHORT).show();
                } else {
                    sw.setOnCheckedChangeListener(null);
                    sw.setChecked(r.allowed); // revert
                    bindSwitch(sw, r);
                    Toast.makeText(this, "Failed to update " + r.label, Toast.LENGTH_SHORT).show();
                }
            });
        });
    }

    private void bindSwitch(final MaterialSwitch sw, final AppRow r) {
        sw.setOnCheckedChangeListener((btn, checked) -> {
            if (checked == r.allowed) return;
            toggle(r, checked, sw);
        });
    }

    private final class Adapter extends BaseAdapter {
        @Override public int getCount() { return rows.size(); }
        @Override public Object getItem(int p) { return rows.get(p); }
        @Override public long getItemId(int p) { return rows.get(p).uid; }

        @NonNull
        @Override
        public View getView(int pos, View convert, @NonNull ViewGroup parent) {
            View v = convert;
            if (v == null) {
                v = LayoutInflater.from(SuperuserActivity.this)
                        .inflate(R.layout.item_su_app, parent, false);
            }
            AppRow r = rows.get(pos);
            ImageView icon = v.findViewById(R.id.suIcon);
            TextView name = v.findViewById(R.id.suName);
            TextView sub = v.findViewById(R.id.suSub);
            MaterialSwitch sw = v.findViewById(R.id.suSwitch);
            if (r.icon != null) icon.setImageDrawable(r.icon); else icon.setImageDrawable(null);
            name.setText(r.label);
            sub.setText(r.pkg + "  (uid " + r.uid + ")");
            sw.setOnCheckedChangeListener(null);
            sw.setChecked(r.allowed);
            bindSwitch(sw, r);
            return v;
        }
    }
}
