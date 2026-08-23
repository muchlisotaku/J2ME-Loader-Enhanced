package ru.playsoftware.j2meloader.scanner;

import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import java.util.ArrayList;
import java.util.List;

import ru.playsoftware.j2meloader.R;

/**
 * Activity: Scan Class
 * Cek PNG dan string di dalam file class/JAR.
 */
public class ScanClassActivity extends AppCompatActivity {

    public static final String EXTRA_JAR_PATH = "jar_path";

    private TextView    tvJarPath;
    private CheckBox    cbExtractStrings;
    private Button      btnScan;
    private Button      btnFilterPng;
    private Button      btnFilterClass;
    private Button      btnShowAll;
    private ProgressBar progressBar;
    private TextView    tvProgress;
    private TextView    tvSummary;
    private ListView    listView;

    private String jarPath;
    private final ScanClassEngine engine = new ScanClassEngine();
    private ArrayAdapter<String> adapter;
    private final List<String> resultStrings = new ArrayList<>();
    private List<ScanClassEngine.ClassScanResult> allResults = new ArrayList<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_scan_class);

        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setTitle("Scan Class");
        }

        jarPath = getIntent().getStringExtra(EXTRA_JAR_PATH);

        tvJarPath        = findViewById(R.id.tv_jar_path);
        cbExtractStrings = findViewById(R.id.cb_extract_strings);
        btnScan          = findViewById(R.id.btn_scan);
        btnFilterPng     = findViewById(R.id.btn_filter_png);
        btnFilterClass   = findViewById(R.id.btn_filter_class);
        btnShowAll       = findViewById(R.id.btn_show_all);
        progressBar      = findViewById(R.id.progress_bar);
        tvProgress       = findViewById(R.id.tv_progress);
        tvSummary        = findViewById(R.id.tv_summary);
        listView         = findViewById(R.id.list_results);

        adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, resultStrings);
        listView.setAdapter(adapter);

        tvJarPath.setText(jarPath != null ? jarPath : "No JAR selected");
        btnScan.setEnabled(jarPath != null);
        btnFilterPng.setEnabled(false);
        btnFilterClass.setEnabled(false);
        btnShowAll.setEnabled(false);

        btnScan.setOnClickListener(v -> startScan());
        btnFilterPng.setOnClickListener(v -> showFiltered(ScanClassEngine.filterPng(allResults)));
        btnFilterClass.setOnClickListener(v -> showFiltered(ScanClassEngine.filterClasses(allResults)));
        btnShowAll.setOnClickListener(v -> showFiltered(allResults));
    }

    private void startScan() {
        allResults.clear();
        resultStrings.clear();
        adapter.notifyDataSetChanged();
        tvSummary.setText("");
        btnScan.setEnabled(false);
        btnFilterPng.setEnabled(false);
        btnFilterClass.setEnabled(false);
        btnShowAll.setEnabled(false);
        progressBar.setVisibility(View.VISIBLE);

        engine.scanJar(jarPath, cbExtractStrings.isChecked(),
                new ScanClassEngine.ScanClassProgress() {
                    @Override
                    public void onProgress(int cur, int total, String entry) {
                        runOnUiThread(() -> {
                            progressBar.setMax(total);
                            progressBar.setProgress(cur);
                            tvProgress.setText(cur + "/" + total + " - " + shorten(entry));
                        });
                    }
                    @Override
                    public void onResult(ScanClassEngine.ClassScanResult result) {
                        runOnUiThread(() -> {
                            allResults.add(result);
                            resultStrings.add(result.toString());
                            adapter.notifyDataSetChanged();
                        });
                    }
                    @Override
                    public void onComplete(List<ScanClassEngine.ClassScanResult> results) {
                        runOnUiThread(() -> {
                            progressBar.setVisibility(View.GONE);
                            long pngOk  = results.stream().filter(r -> r.type == ScanClassEngine.EntryType.PNG && r.isPngValid).count();
                            long pngErr = results.stream().filter(r -> r.type == ScanClassEngine.EntryType.PNG && !r.isPngValid).count();
                            long cls    = results.stream().filter(r -> r.type == ScanClassEngine.EntryType.CLASS).count();
                            tvSummary.setText("Total: " + results.size()
                                    + "  PNG OK: " + pngOk
                                    + "  PNG Error: " + pngErr
                                    + "  Class: " + cls);
                            btnScan.setEnabled(true);
                            btnFilterPng.setEnabled(true);
                            btnFilterClass.setEnabled(true);
                            btnShowAll.setEnabled(true);
                        });
                    }
                    @Override
                    public void onError(String error) {
                        runOnUiThread(() -> {
                            progressBar.setVisibility(View.GONE);
                            tvProgress.setText("Error: " + error);
                            btnScan.setEnabled(true);
                            toast(error);
                        });
                    }
                });
    }

    private void showFiltered(List<ScanClassEngine.ClassScanResult> filtered) {
        resultStrings.clear();
        for (ScanClassEngine.ClassScanResult r : filtered) {
            resultStrings.add(r.toString());
            if (r.type == ScanClassEngine.EntryType.CLASS && !r.strings.isEmpty()) {
                for (String s : r.strings) {
                    if (s.length() > 3) resultStrings.add("    -> \"" + s + "\"");
                }
            }
        }
        adapter.notifyDataSetChanged();
        tvProgress.setText("Menampilkan " + filtered.size() + " entri");
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) { finish(); return true; }
        return super.onOptionsItemSelected(item);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        engine.cancel();
    }

    private String shorten(String s) {
        return s.length() > 45 ? "..." + s.substring(s.length() - 45) : s;
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }
}
