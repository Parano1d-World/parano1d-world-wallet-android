package org.parano1d.courier;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.journeyapps.barcodescanner.BarcodeCallback;
import com.journeyapps.barcodescanner.BarcodeResult;
import com.journeyapps.barcodescanner.DecoratedBarcodeView;

/**
 * iOS 61 ColdQRScanner: keeps reading QR codes and collects the parts of one cold wallet code (ColdQR), then returns
 * the checked body. Shows "N of M parts" while a moving code is read.
 */
public final class ColdScanActivity extends Activity {
    static final String BODY = "paramo1d.cold.body", PROMPT = "paramo1d.cold.prompt";
    private DecoratedBarcodeView scanner;
    private TextView note;
    private final ColdQR.Assembler assembler = new ColdQR.Assembler();
    private String last = "";

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (!getSharedPreferences("interface", MODE_PRIVATE).getBoolean("allow_screenshots", false)) getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        getWindow().setStatusBarColor(Color.rgb(16, 20, 19)); getWindow().setNavigationBarColor(Color.rgb(16, 20, 19));
        float density = getResources().getDisplayMetrics().density; int padding = Math.round(12 * density);
        FrameLayout root = new FrameLayout(this);
        scanner = new DecoratedBarcodeView(this);
        scanner.setStatusText("");
        root.addView(scanner, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout toolbar = new LinearLayout(this); toolbar.setGravity(Gravity.CENTER_VERTICAL); toolbar.setPadding(padding, padding, padding, padding); toolbar.setBackgroundColor(0xe6101413);
        Button back = new Button(this); back.setText("‹"); back.setTextSize(28); back.setTextColor(Color.WHITE); back.setBackgroundColor(Color.TRANSPARENT);
        back.setContentDescription("Cancel scan"); back.setOnClickListener(v -> { setResult(RESULT_CANCELED); finish(); });
        toolbar.addView(back, new LinearLayout.LayoutParams(Math.round(48 * density), Math.round(48 * density)));
        TextView title = new TextView(this); title.setText("Scan cold wallet code"); title.setTextColor(Color.WHITE); title.setTextSize(18);
        toolbar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(toolbar, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        note = new TextView(this); note.setTextColor(Color.WHITE); note.setTextSize(16); note.setPadding(padding, padding, padding, padding); note.setBackgroundColor(0xb3000000);
        String prompt = getIntent().getStringExtra(PROMPT); note.setText(prompt == null ? "Point the camera at the code on the other phone." : prompt);
        FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM); at.setMargins(padding, padding, padding, padding * 3);
        root.addView(note, at);
        setContentView(root);
        if (android.os.Build.VERSION.SDK_INT >= 35) toolbar.setOnApplyWindowInsetsListener((view, insets) -> {
            android.graphics.Insets bars = insets.getInsets(android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.displayCutout());
            view.setPadding(padding + bars.left, padding + bars.top, padding + bars.right, padding); return insets;
        });
        scanner.getBarcodeView().setDecoderFactory(new com.journeyapps.barcodescanner.DefaultDecoderFactory(java.util.Collections.singletonList(com.google.zxing.BarcodeFormat.QR_CODE)));
        scanner.decodeContinuous(new BarcodeCallback() {
            @Override public void barcodeResult(BarcodeResult result) { found(result.getText()); }
        });
        if (checkSelfPermission(android.Manifest.permission.CAMERA) != android.content.pm.PackageManager.PERMISSION_GRANTED) requestPermissions(new String[]{android.Manifest.permission.CAMERA}, 1);
    }
    private void found(String text) {
        if (text == null || text.equals(last)) return; // the same frame is read many times a second
        last = text;
        switch (assembler.add(text)) {
            case ColdQR.Assembler.PROGRESS: note.setText(assembler.have() + " of " + assembler.total + " parts. Hold steady."); break;
            case ColdQR.Assembler.FAILED: note.setText(assembler.reason); break;
            case ColdQR.Assembler.DONE:
                scanner.pause();
                setResult(RESULT_OK, new Intent().putExtra(BODY, android.util.Base64.encodeToString(assembler.body, android.util.Base64.NO_WRAP)));
                finish(); break;
            default: note.setText("That isn't a cold wallet code."); break;
        }
    }
    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (results.length == 0 || results[0] != android.content.pm.PackageManager.PERMISSION_GRANTED) { note.setText("Allow the camera to scan the code."); }
        else scanner.resume();
    }
    @Override protected void onResume() { super.onResume(); if (checkSelfPermission(android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED) scanner.resume(); }
    @Override protected void onPause() { super.onPause(); scanner.pause(); }
}
