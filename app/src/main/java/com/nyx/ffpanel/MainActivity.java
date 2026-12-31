package com.nyx.ffpanel;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.hardware.display.DisplayManager;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import rikka.shizuku.Shizuku;

public class MainActivity extends AppCompatActivity {

    private static final int SHIZUKU_REQ = 1001;

    private TextView statusText;
    private MediaProjectionManager projectionManager;
    private int captureResult = 0;
    private Intent captureData = null;

    private final ActivityResultLauncher<Intent> overlayPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (canDrawOverlays()) {
                    requestShizukuThenStart();
                } else {
                    Toast.makeText(this, R.string.permission_needed, Toast.LENGTH_LONG).show();
                }
            });

    private final ActivityResultLauncher<Intent> captureLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                    captureResult = result.getResultCode();
                    captureData = result.getData();
                    try {
                        MediaProjection mp = projectionManager.getMediaProjection(captureResult, captureData);
                        if (mp != null) ProjectionHolder.set(mp);
                        else ProjectionHolder.error("getMediaProjection retornou null");
                    } catch (Throwable e) {
                        ProjectionHolder.error("captura: " + e.getMessage());
                    }
                    startOverlayService();
                } else {
                    Toast.makeText(this, "Permissão de captura negada", Toast.LENGTH_LONG).show();
                }
            });

    private final ActivityResultLauncher<String> notificationPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), ignored -> {});

    private final Shizuku.OnRequestPermissionResultListener shizukuListener = (code, result) -> {
        if (code == SHIZUKU_REQ) {
            if (result == PackageManager.PERMISSION_GRANTED) {
                requestCapture();
            } else {
                Toast.makeText(this, "Permita o Shizuku para usar sem root", Toast.LENGTH_LONG).show();
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        statusText = findViewById(R.id.statusText);
        Button btnStart = findViewById(R.id.btnStart);
        Button btnStop = findViewById(R.id.btnStop);
        projectionManager = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);

        Shizuku.addRequestPermissionResultListener(shizukuListener);
        refreshStatus();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
        }

        btnStart.setOnClickListener(v -> {
            if (canDrawOverlays()) {
                requestShizukuThenStart();
            } else {
                requestOverlayPermission();
            }
        });

        btnStop.setOnClickListener(v -> stopOverlayService());
    }

    @Override
    protected void onDestroy() {
        try { Shizuku.removeRequestPermissionResultListener(shizukuListener); } catch (Throwable ignored) {}
        super.onDestroy();
    }

    private void refreshStatus() {
        StringBuilder info = new StringBuilder();
        info.append(NativeBridge.stringFromJNI()).append('\n');
        if (RootShell.hasRoot()) {
            info.append("modo: root (").append(RootShell.suBinary()).append(")\n");
        } else if (ShizukuBridge.available()) {
            info.append("modo: Shizuku (sem root)\n");
        } else if (ShizukuBridge.isInstalled()) {
            info.append("modo: Shizuku instalado, permitir acesso\n");
        } else {
            info.append("modo: sem root — instale e ative o Shizuku\n");
        }
        String target = ConfigStore.findRunningTarget();
        info.append("alvo: ").append(target.isEmpty() ? "jogo não aberto" : target).append('\n');
        String json = ConfigStore.readAsset(this, "offsets.json");
        NativeBridge.loadConfig(ConfigStore.toNativeConfig(json));
        info.append(NativeBridge.status());
        statusText.setText(info.toString());
    }

    private void requestShizukuThenStart() {
        if (RootShell.hasRoot() || ShizukuBridge.available()) {
            requestCapture();
            return;
        }
        if (!ShizukuBridge.isInstalled()) {
            Toast.makeText(this, "Instale o app Shizuku e ative a depuração sem fio", Toast.LENGTH_LONG).show();
            return;
        }
        try {
            Shizuku.requestPermission(SHIZUKU_REQ);
        } catch (Throwable e) {
            Toast.makeText(this, "Shizuku: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void requestCapture() {
        captureLauncher.launch(projectionManager.createScreenCaptureIntent());
    }

    private boolean canDrawOverlays() {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this);
    }

    private void requestOverlayPermission() {
        Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + getPackageName()));
        overlayPermissionLauncher.launch(intent);
    }

    private void startOverlayService() {
        Intent intent = new Intent(this, OverlayService.class);
        intent.putExtra("capture_result", captureResult);
        intent.putExtra("capture_data", captureData);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent);
        } else {
            startService(intent);
        }
        statusText.setText("Painel iniciado. Abra o Free Fire.");
        Toast.makeText(this, "Overlay iniciado", Toast.LENGTH_SHORT).show();
    }

    private void stopOverlayService() {
        stopService(new Intent(this, OverlayService.class));
        statusText.setText("Painel parado.");
        refreshStatus();
    }
}
