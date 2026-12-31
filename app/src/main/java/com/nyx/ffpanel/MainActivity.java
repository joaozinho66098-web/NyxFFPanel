package com.nyx.ffpanel;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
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

public class MainActivity extends AppCompatActivity {

    private TextView statusText;
    private final ActivityResultLauncher<Intent> overlayPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (canDrawOverlays()) {
                    startOverlayService();
                } else {
                    Toast.makeText(this, R.string.permission_needed, Toast.LENGTH_LONG).show();
                }
            });

    private final ActivityResultLauncher<String> notificationPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), ignored -> {});

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        statusText = findViewById(R.id.statusText);
        Button btnStart = findViewById(R.id.btnStart);
        Button btnStop = findViewById(R.id.btnStop);

        StringBuilder info = new StringBuilder();
        info.append(NativeBridge.stringFromJNI()).append('\n');
        boolean root = RootShell.hasRoot();
        info.append("root: ").append(root
                ? "OK (" + RootShell.suBinary() + ")"
                : "SEM ROOT — use VMOS (root virtual, sem root no celular)").append('\n');
        String target = ConfigStore.findRunningTarget();
        info.append("alvo: ").append(target.isEmpty() ? "jogo não aberto" : target).append('\n');
        String json = ConfigStore.readAsset(this, "offsets.json");
        NativeBridge.loadConfig(ConfigStore.toNativeConfig(json));
        info.append(NativeBridge.status());
        statusText.setText(info.toString());

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
        }

        btnStart.setOnClickListener(v -> {
            if (canDrawOverlays()) {
                startOverlayService();
            } else {
                requestOverlayPermission();
            }
        });

        btnStop.setOnClickListener(v -> stopOverlayService());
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
    }
}
