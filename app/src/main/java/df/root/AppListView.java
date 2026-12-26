package df.root;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;

import com.google.android.material.materialswitch.MaterialSwitch;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Searchable app list with a per-app switch to grant/revoke root live through
 * the KernelSU control fd (df.root is the crowned manager). No reboot, no app
 * restart.
 */
public final class AppListView {

    private final Context ctx;
    private final EditText search;
    private final ListView list;
    private final TextView empty;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final List<AppRow> all = new ArrayList<>();
    private final List<AppRow> shown = new ArrayList<>();
    private final Adapter adapter = new Adapter();
    private boolean loaded = false;

    static final class AppRow {
        CharSequence label;
        String pkg;
        int uid;
        Drawable icon;
        boolean on;      // granted
    }

    AppListView(Context ctx, EditText search, ListView list, TextView empty) {
        this.ctx = ctx;
        this.search = search;
        this.list = list;
        this.empty = empty;
        list.setAdapter(adapter);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { filter(s.toString()); }
            @Override public void afterTextChanged(Editable s) {}
        });
    }

    /** Load once; call again to force a refresh. */
    void ensureLoaded() {
        if (loaded) return;
        loaded = true;
        reload();
    }

    void reload() {
        setEmpty("Loading…");
        io.execute(() -> {
            if (!Su.available()) {
                setEmpty("Not available yet.\nTap Launch Root first, then come back.");
                return;
            }
            final Set<Integer> allowed = Su.allowedUids();
            PackageManager pm = ctx.getPackageManager();
            List<ApplicationInfo> apps = pm.getInstalledApplications(0);
            final List<AppRow> out = new ArrayList<>();
            for (ApplicationInfo ai : apps) {
                if (ai.uid < 10000) continue;                 // skip system uids
                if ("df.root".equals(ai.packageName)) continue; // never our own app
                AppRow r = new AppRow();
                r.pkg = ai.packageName;
                r.uid = ai.uid;
                r.label = pm.getApplicationLabel(ai);
                try { r.icon = pm.getApplicationIcon(ai); } catch (Throwable ignored) {}
                r.on = allowed.contains(ai.uid);
                out.add(r);
            }
            final Collator col = Collator.getInstance();
            Collections.sort(out, (a, b) -> {
                if (a.on != b.on) return a.on ? -1 : 1;       // granted first
                return col.compare(a.label.toString(), b.label.toString());
            });
            main.post(() -> {
                all.clear();
                all.addAll(out);
                filter(search.getText().toString());
                setEmpty(out.isEmpty() ? "No apps found." : null);
            });
        });
    }

    private void filter(String q) {
        final String needle = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        shown.clear();
        if (needle.isEmpty()) {
            shown.addAll(all);
        } else {
            for (AppRow r : all) {
                if (r.label.toString().toLowerCase(Locale.ROOT).contains(needle)
                        || r.pkg.toLowerCase(Locale.ROOT).contains(needle)) {
                    shown.add(r);
                }
            }
        }
        adapter.notifyDataSetChanged();
    }

    private void setEmpty(final String msg) {
        main.post(() -> {
            if (msg == null) { empty.setVisibility(View.GONE); }
            else { empty.setText(msg); empty.setVisibility(View.VISIBLE); }
        });
    }

    private void toggle(final AppRow r, final boolean on, final MaterialSwitch sw) {
        sw.setEnabled(false);
        io.execute(() -> {
            final boolean ok = Su.grant(r.uid, r.pkg, on);
            main.post(() -> {
                sw.setEnabled(true);
                if (ok) {
                    r.on = on;
                    Toast.makeText(ctx,
                            (on ? "Granted root: " : "Revoked root: ") + r.label,
                            Toast.LENGTH_SHORT).show();
                } else {
                    sw.setOnCheckedChangeListener(null);
                    sw.setChecked(r.on);
                    bindSwitch(sw, r);
                    Toast.makeText(ctx, "Failed to update " + r.label, Toast.LENGTH_SHORT).show();
                }
            });
        });
    }

    private void bindSwitch(final MaterialSwitch sw, final AppRow r) {
        sw.setOnCheckedChangeListener((btn, checked) -> {
            if (checked == r.on) return;
            toggle(r, checked, sw);
        });
    }

    private final class Adapter extends BaseAdapter {
        @Override public int getCount() { return shown.size(); }
        @Override public Object getItem(int p) { return shown.get(p); }
        @Override public long getItemId(int p) { return shown.get(p).uid; }

        @NonNull
        @Override
        public View getView(int pos, View convert, @NonNull ViewGroup parent) {
            View v = convert;
            if (v == null) {
                v = LayoutInflater.from(ctx).inflate(R.layout.item_su_app, parent, false);
            }
            AppRow r = shown.get(pos);
            ImageView icon = v.findViewById(R.id.suIcon);
            TextView name = v.findViewById(R.id.suName);
            TextView sub = v.findViewById(R.id.suSub);
            MaterialSwitch sw = v.findViewById(R.id.suSwitch);
            if (r.icon != null) icon.setImageDrawable(r.icon); else icon.setImageDrawable(null);
            name.setText(r.label);
            sub.setText(r.pkg + "  (uid " + r.uid + ")");
            sw.setOnCheckedChangeListener(null);
            sw.setChecked(r.on);
            bindSwitch(sw, r);
            return v;
        }
    }
}
