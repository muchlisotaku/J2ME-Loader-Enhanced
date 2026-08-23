package ru.playsoftware.j2meloader.scanner;

import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import java.util.ArrayList;
import java.util.List;

import ru.playsoftware.j2meloader.R;

/**
 * Activity: Scan String
 * Cari string di dalam file JAR/class.
 */
public class ScanStringActivity extends AppCompatActivity {

    public static final String EXTRA_JAR_PATH = "jar_path";

    private TextView    tvJarPath;
    private EditText    etQuery;
    private CheckBox    cbRegex;
    private CheckBox    cbCaseSensitive;
    private Button      btnScan;
    private Button      btnClear;
    private ProgressBar progressBar;
    private TextView    tvProgress;
    private ListView    listView;

    private String jarPath;
    private final ScanStringEngine engine = new ScanStringEngine();
    private ArrayAdapter<String> adapter;
    private final List<String> resultStrings = new ArrayList<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_scan_string);

        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setTitle("Scan String");
        }

        jarPath = getIntent().getStringExtra(EXTRA_JAR_PATH);

        tvJarPath       = findViewById(R.id.tv_jar_path);
        etQuery         = findViewById(R.id.et_query);
        cbRegex         = findViewById(R.id.cb_regex);
        cbCaseSensitive = findViewById(R.id.cb_case_sensitive);
        btnScan         = findViewById(R.id.btn_scan);
        btnClear        = findViewById(R.id.btn_clear);
        progressBar     = findViewById(R.id.progress_bar);
        tvProgress      = findViewById(R.id.tv_progress);
        listView        = findViewById(R.id.list_results);

        adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, resultStrings);
        listView.setAdapter(adapter);

        tvJarPath.setText(jarPath != null ? jarPath : "No JAR selected");
        btnScan.setEnabled(jarPath != null);

        btnScan.setOnClickListener(v -> startScan());
        btnClear.setOnClickListener(v -> clearResults());
    }

    private void startScan() {
        String query = etQuery.getText().toString().trim();
        if (query.isEmpty()) { toast("Masukkan kata yang dicari"); return; }

        clearResults();
        btnScan.setEnabled(false);
        progressBar.setVisibility(View.VISIBLE);

        engine.scanJar(jarPath, query, cbRegex.isChecked(), cbCaseSensitive.isChecked(),
                new ScanStringEngine.ScanProgress() {
                    @Override
                    public void onProgress(int cur, int total, String entry) {
                        runOnUiThread(() -> {
                            progressBar.setMax(total);
                            progressBar.setProgress(cur);
                            tvProgress.setText(cur + "/" + total + " - " + shorten(entry));
                        });
                    }
                    @Override
                    public void onResult(ScanStringEngine.ScanResult result) {
                        runOnUiThread(() -> {
                            resultStrings.add(result.toString());
                            adapter.notifyDataSetChanged();
                        });
                    }
                    @Override
                    public void onComplete(List<ScanStringEngine.ScanResult> results) {
                        runOnUiThread(() -> {
                            progressBar.setVisibility(View.GONE);
                            tvProgress.setText("Selesai - " + results.size() + " hasil");
                            btnScan.setEnabled(true);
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

    private void clearResults() {
        engine.cancel();
        resultStrings.clear();
        adapter.notifyDataSetChanged();
        tvProgress.setText("");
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
