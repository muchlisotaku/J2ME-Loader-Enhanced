package ru.playsoftware.j2meloader.gameguardian;

import android.app.AlertDialog;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.MenuItem;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import java.util.ArrayList;
import java.util.List;

import ru.playsoftware.j2meloader.R;

/**
 * Activity: GameGuardian
 * Search, patch, dan freeze nilai memori MIDlet yang sedang berjalan.
 */
public class GameGuardianActivity extends AppCompatActivity {

    private TextView  tvStatus;
    private EditText  etSearchValue;
    private Spinner   spinnerType;
    private Button    btnAttach;
    private Button    btnSearch;
    private Button    btnRefine;
    private Button    btnFilterChanged;
    private Button    btnUndo;
    private Button    btnUnfreezeAll;
    private ListView  listResults;
    private TextView  tvResultCount;

    private final MemoryEngine engine = new MemoryEngine();
    private ArrayAdapter<String> adapter;
    private final List<String> resultStrings = new ArrayList<>();
    private List<MemoryEngine.MemoryAddress> lastAddresses = new ArrayList<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_gameguardian);

        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setTitle("GameGuardian");
        }

        tvStatus         = findViewById(R.id.tv_gg_status);
        etSearchValue    = findViewById(R.id.et_search_value);
        spinnerType      = findViewById(R.id.spinner_type);
        btnAttach        = findViewById(R.id.btn_attach);
        btnSearch        = findViewById(R.id.btn_search);
        btnRefine        = findViewById(R.id.btn_refine);
        btnFilterChanged = findViewById(R.id.btn_filter_changed);
        btnUndo          = findViewById(R.id.btn_undo);
        btnUnfreezeAll   = findViewById(R.id.btn_unfreeze_all);
        listResults      = findViewById(R.id.list_gg_results);
        tvResultCount    = findViewById(R.id.tv_result_count);

        ArrayAdapter<String> typeAdapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item,
                new String[]{"AUTO", "INT", "FLOAT", "DOUBLE", "LONG", "SHORT", "BYTE", "STRING"});
        typeAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinnerType.setAdapter(typeAdapter);

        adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, resultStrings);
        listResults.setAdapter(adapter);

        listResults.setOnItemClickListener((parent, view, pos, id) -> {
            if (pos < lastAddresses.size()) showPatchDialog(lastAddresses.get(pos));
        });

        btnAttach.setOnClickListener(v -> attachDemoMemory());
        btnSearch.setOnClickListener(v -> doSearch());
        btnRefine.setOnClickListener(v -> doRefine());
        btnFilterChanged.setOnClickListener(v -> doFilterChanged());
        btnUndo.setOnClickListener(v -> doUndo());
        btnUnfreezeAll.setOnClickListener(v -> {
            engine.unfreezeAll();
            toast("Semua freeze dilepas");
        });

        setButtonsEnabled(false);
    }

    private void attachDemoMemory() {
        int size = 64 * 1024;
        byte[] mem = new byte[size];
        java.util.Random rnd = new java.util.Random(42);
        rnd.nextBytes(mem);
        writeInt(mem, 0x100, 1000);
        writeInt(mem, 0x200, 999);
        writeInt(mem, 0x300, 100);
        writeInt(mem, 0x400, 100);
        engine.attachMemory(mem, 0x1000);
        tvStatus.setText("Attached - 64KB @ 0x1000 (demo)\nCoba cari nilai: 1000");
        setButtonsEnabled(true);
        toast("Demo memory aktif. Cari nilai 1000");
    }

    private void doSearch() {
        if (!engine.isAttached()) { toast("Attach memory dulu"); return; }
        String val = etSearchValue.getText().toString().trim();
        if (val.isEmpty()) { toast("Masukkan nilai"); return; }
        MemoryEngine.ValueType type = getSelectedType();
        lastAddresses = engine.search(val, type);
        refreshList(lastAddresses);
        tvStatus.setText("Search '" + val + "' [" + type + "] -> " + lastAddresses.size() + " hasil");
    }

    private void doRefine() {
        if (!engine.isAttached()) { toast("Attach memory dulu"); return; }
        String val = etSearchValue.getText().toString().trim();
        if (val.isEmpty()) { toast("Masukkan nilai baru"); return; }
        MemoryEngine.ValueType type = getSelectedType();
        lastAddresses = engine.refine(val, type);
        refreshList(lastAddresses);
        tvStatus.setText("Refined -> " + lastAddresses.size() + " hasil");
    }

    private void doFilterChanged() {
        if (!engine.isAttached()) { toast("Attach memory dulu"); return; }
        lastAddresses = engine.filterChanged();
        refreshList(lastAddresses);
        tvStatus.setText("Filter changed -> " + lastAddresses.size() + " hasil");
    }

    private void doUndo() {
        if (engine.undoLastPatch()) toast("Patch terakhir di-undo");
        else toast("Tidak ada patch untuk di-undo");
    }

    private void showPatchDialog(MemoryEngine.MemoryAddress ma) {
        View dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_patch_gg, null);
        TextView tvAddr  = dialogView.findViewById(R.id.tv_patch_addr);
        TextView tvCur   = dialogView.findViewById(R.id.tv_patch_current);
        EditText etNew   = dialogView.findViewById(R.id.et_patch_new_value);

        tvAddr.setText(String.format("Alamat: 0x%08X", ma.address));
        byte[] current = engine.readBytes(ma.address, ma.originalBytes.length);
        tvCur.setText("Nilai sekarang: " + MemoryEngine.bytesToValue(current, ma.type));

        new AlertDialog.Builder(this)
                .setTitle("Patch / Freeze")
                .setView(dialogView)
                .setPositiveButton("Patch", (d, w) -> {
                    String nv = etNew.getText().toString().trim();
                    if (nv.isEmpty()) return;
                    if (engine.patch(ma.address, nv, ma.type))
                        toast("Patched 0x" + Integer.toHexString(ma.address) + " = " + nv);
                    else toast("Patch gagal");
                })
                .setNeutralButton("Freeze", (d, w) -> {
                    String nv = etNew.getText().toString().trim();
                    if (nv.isEmpty()) return;
                    engine.freeze(ma.address, nv, ma.type);
                    toast("Frozen @ 0x" + Integer.toHexString(ma.address));
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private void refreshList(List<MemoryEngine.MemoryAddress> addresses) {
        resultStrings.clear();
        lastAddresses = new ArrayList<>(addresses);
        for (MemoryEngine.MemoryAddress ma : addresses) resultStrings.add(ma.toString());
        adapter.notifyDataSetChanged();
        tvResultCount.setText(addresses.size() + " hasil");
    }

    private MemoryEngine.ValueType getSelectedType() {
        switch (spinnerType.getSelectedItem().toString()) {
            case "INT":    return MemoryEngine.ValueType.INT;
            case "FLOAT":  return MemoryEngine.ValueType.FLOAT;
            case "DOUBLE": return MemoryEngine.ValueType.DOUBLE;
            case "LONG":   return MemoryEngine.ValueType.LONG;
            case "SHORT":  return MemoryEngine.ValueType.SHORT;
            case "BYTE":   return MemoryEngine.ValueType.BYTE;
            case "STRING": return MemoryEngine.ValueType.STRING_UTF8;
            default:       return MemoryEngine.ValueType.AUTO;
        }
    }

    private void setButtonsEnabled(boolean enabled) {
        btnSearch.setEnabled(enabled);
        btnRefine.setEnabled(enabled);
        btnFilterChanged.setEnabled(enabled);
        btnUndo.setEnabled(enabled);
        btnUnfreezeAll.setEnabled(enabled);
    }

    private static void writeInt(byte[] mem, int offset, int value) {
        mem[offset]   = (byte)(value >> 24);
        mem[offset+1] = (byte)(value >> 16);
        mem[offset+2] = (byte)(value >> 8);
        mem[offset+3] = (byte)(value);
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) { finish(); return true; }
        return super.onOptionsItemSelected(item);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        engine.unfreezeAll();
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }
}
