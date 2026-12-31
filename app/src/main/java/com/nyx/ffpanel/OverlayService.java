package com.nyx.ffpanel;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import androidx.core.app.NotificationCompat;

public class OverlayService extends Service {

    private static final String CHANNEL_ID = "nyx_ff_panel_channel";
    private static final int NOTIF_ID = 1001;
    private static final int POLL_INTERVAL_MS = 16;
    private static final int AIM_INTERVAL_MS = 160;

    private WindowManager windowManager;
    private View panelView;
    private EspOverlayView espView;
    private WindowManager.LayoutParams panelParams;
    private WindowManager.LayoutParams espParams;
    private boolean minimized = false;
    private TextView statusLine;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private Thread pollThread;
    private volatile boolean running = false;
    private long lastAimAt = 0;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        startAsForeground();
        initializeEngine();
        createEspLayer();
        createPanel();
        startPolling();
    }

    private void startAsForeground() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "Nyx FF Panel", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("Painel flutuante");
            if (nm != null) nm.createNotificationChannel(channel);
        }
        Notification notification = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("Nyx FF Panel")
                .setContentText("Painel flutuante ativo")
                .setSmallIcon(android.R.drawable.ic_menu_manage)
                .setOngoing(true)
                .build();
        startForeground(NOTIF_ID, notification);
    }

    private void initializeEngine() {
        String json = ConfigStore.readAsset(this, "offsets.json");
        NativeBridge.loadConfig(ConfigStore.toNativeConfig(json));
        if (!RootShell.hasRoot()) {
            setStatus("SEM ROOT — rode o jogo e o painel dentro do VMOS");
            return;
        }
        String target = ConfigStore.findRunningTarget();
        int pid = RootShell.pidOf(target.isEmpty() ? ConfigStore.TARGET_PACKAGES[0] : target);
        if (pid > 0) {
            NativeBridge.attach(pid);
        }
    }

    private int overlayType() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
    }

    private void createEspLayer() {
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        espView = new EspOverlayView(this);
        espParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE |
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE |
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN |
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        espParams.gravity = Gravity.TOP | Gravity.START;
        espParams.screenBrightness = 1f;
        windowManager.addView(espView, espParams);
    }

    private void createPanel() {
        panelView = LayoutInflater.from(this).inflate(R.layout.overlay_panel, null);
        panelParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE |
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN |
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        panelParams.gravity = Gravity.TOP | Gravity.START;
        panelParams.x = 80;
        panelParams.y = 180;

        setupControls(panelView);
        enableDrag(panelView.findViewById(R.id.header));
        windowManager.addView(panelView, panelParams);
    }

    private void setupControls(View root) {
        Switch swAimbot = root.findViewById(R.id.swAimbot);
        Switch swAimlock = root.findViewById(R.id.swAimlock);
        Switch swEsp = root.findViewById(R.id.swEsp);
        Switch swNoRecoil = root.findViewById(R.id.swNoRecoil);
        Switch swSpeed = root.findViewById(R.id.swSpeed);
        Switch swAntiban = root.findViewById(R.id.swAntiban);
        SeekBar seekFov = root.findViewById(R.id.seekFov);
        TextView fovLabel = root.findViewById(R.id.fovLabel);
        statusLine = root.findViewById(R.id.statusLine);
        TextView btnClose = root.findViewById(R.id.btnClose);
        TextView btnMinimize = root.findViewById(R.id.btnMinimize);
        TextView btnRefresh = root.findViewById(R.id.btnRefresh);
        ViewGroup panelRoot = root.findViewById(R.id.panelRoot);

        swAimbot.setChecked(NativeBridge.getAimbot());
        swAimlock.setChecked(NativeBridge.getAimlock());
        swEsp.setChecked(NativeBridge.getEsp());
        swNoRecoil.setChecked(NativeBridge.getNoRecoil());
        swSpeed.setChecked(NativeBridge.getSpeed());
        swAntiban.setChecked(NativeBridge.getAntiban());
        seekFov.setProgress(NativeBridge.getFov());
        fovLabel.setText("FOV: " + NativeBridge.getFov());

        swAimbot.setOnCheckedChangeListener((b, v) -> {
            NativeBridge.setAimbot(v);
            setStatus("Aimbot: " + (v ? "ON" : "OFF"));
        });
        swAimlock.setOnCheckedChangeListener((b, v) -> {
            NativeBridge.setAimlock(v);
            setStatus("Aimlock: " + (v ? "ON" : "OFF"));
        });
        swEsp.setOnCheckedChangeListener((b, v) -> {
            NativeBridge.setEsp(v);
            setStatus("ESP: " + (v ? "ON" : "OFF"));
        });
        swNoRecoil.setOnCheckedChangeListener((b, v) -> {
            NativeBridge.setNoRecoil(v);
            setStatus("No Recoil: " + (v ? "ON" : "OFF"));
        });
        swSpeed.setOnCheckedChangeListener((b, v) -> {
            NativeBridge.setSpeed(v);
            setStatus("Speed: " + (v ? "ON" : "OFF"));
        });
        swAntiban.setOnCheckedChangeListener((b, v) -> {
            NativeBridge.setAntiban(v);
            setStatus("Patch guard: " + (v ? "ON" : "OFF"));
        });

        seekFov.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int val = Math.max(30, progress);
                fovLabel.setText("FOV: " + val);
                NativeBridge.setFov(val);
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {
                setStatus("FOV: " + NativeBridge.getFov());
            }
        });

        btnRefresh.setOnClickListener(v -> initializeEngine());
        btnClose.setOnClickListener(v -> stopSelf());

        btnMinimize.setOnClickListener(v -> {
            minimized = !minimized;
            for (int i = 1; i < panelRoot.getChildCount(); i++) {
                panelRoot.getChildAt(i).setVisibility(minimized ? View.GONE : View.VISIBLE);
            }
            btnMinimize.setText(minimized ? "+" : "—");
        });
    }

    private void setStatus(String text) {
        mainHandler.post(() -> {
            if (statusLine != null) statusLine.setText(text + " | " + NativeBridge.status());
        });
    }

    private void enableDrag(View dragHandle) {
        dragHandle.setOnTouchListener(new View.OnTouchListener() {
            private int initialX, initialY;
            private float initialTouchX, initialTouchY;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        initialX = panelParams.x;
                        initialY = panelParams.y;
                        initialTouchX = event.getRawX();
                        initialTouchY = event.getRawY();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        panelParams.x = initialX + (int) (event.getRawX() - initialTouchX);
                        panelParams.y = initialY + (int) (event.getRawY() - initialTouchY);
                        if (panelView != null && windowManager != null) {
                            windowManager.updateViewLayout(panelView, panelParams);
                        }
                        return true;
                }
                return false;
            }
        });
    }

    private void startPolling() {
        running = true;
        pollThread = new Thread(() -> {
            while (running) {
                try {
                    if (RootShell.hasRoot()) {
                        String pkg = ConfigStore.findRunningTarget();
                        if (!pkg.isEmpty()) {
                            int pid = RootShell.pidOf(pkg);
                            if (pid > 0 && NativeBridge.status().contains("pid=0")) {
                                NativeBridge.attach(pid);
                            }
                        }
                    }

                    int w = getResources().getDisplayMetrics().widthPixels;
                    int h = getResources().getDisplayMetrics().heightPixels;

                    boolean espOn = NativeBridge.getEsp();
                    boolean aimOn = NativeBridge.getAimbot() || NativeBridge.getAimlock();
                    if (espOn || aimOn) {
                        int count = NativeBridge.collectEsp(
                                espView.buffer(), EspOverlayView.maxTargets(), w, h);
                        mainHandler.post(() -> espView.update(
                                espOn ? count : 0, NativeBridge.getFov(), espOn, true));
                        if (aimOn && System.currentTimeMillis() - lastAimAt >= AIM_INTERVAL_MS) {
                            float[] target = NativeBridge.findAimTarget(w, h);
                            if (target != null) {
                                RootShell.swipe(w / 2, h / 2,
                                        Math.round(target[0]), Math.round(target[1]), 40);
                                lastAimAt = System.currentTimeMillis();
                            }
                        }
                    } else {
                        mainHandler.post(() -> espView.update(0, NativeBridge.getFov(), false, true));
                    }
                    Thread.sleep(POLL_INTERVAL_MS);
                } catch (InterruptedException e) {
                    break;
                } catch (Throwable ignored) {
                    try { Thread.sleep(100); } catch (InterruptedException e) { break; }
                }
            }
        }, "nyx-esp-loop");
        pollThread.start();
    }

    @Override
    public void onDestroy() {
        running = false;
        if (pollThread != null) pollThread.interrupt();
        NativeBridge.detach();
        if (windowManager != null) {
            if (panelView != null) {
                try { windowManager.removeView(panelView); } catch (Exception ignored) {}
            }
            if (espView != null) {
                try { windowManager.removeView(espView); } catch (Exception ignored) {}
            }
        }
        panelView = null;
        espView = null;
        super.onDestroy();
    }
}
