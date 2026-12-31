package com.nyx.ffpanel;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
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
    private static final int POLL_INTERVAL_MS = 130;
    private static final int AIM_INTERVAL_MS = 220;
    private static final int RECOIL_INTERVAL_MS = 160;
    private static final int SPRINT_INTERVAL_MS = 1200;
    private static final int STATUS_INTERVAL_MS = 2000;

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
    private long lastRecoilAt = 0;
    private long lastSprintAt = 0;
    private long lastStatusAt = 0;

    private boolean rootMode;
    private boolean shizukuMode;
    private int currentPid = 0;
    private int targetCount = 0;
    private ScreenScanner scanner;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && scanner == null) {
            int result = intent.getIntExtra("capture_result", 0);
            Intent data = intent.getParcelableExtra("capture_data");
            if (result != 0 && data != null) {
                initScanner(result, data);
            }
        }
        initializeEngine();
        return START_STICKY;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        startAsForeground();
        rootMode = RootShell.hasRoot();
        shizukuMode = !rootMode && ShizukuBridge.available();
        if (shizukuMode && ProjectionHolder.peek() != null) initScanner(0, null);
        initializeEngine();
        createEspLayer();
        createPanel();
        startPolling();
    }

    private void initScanner(int resultCode, Intent data) {
        try {
            MediaProjection mp = ProjectionHolder.take();
            if (mp == null && resultCode != 0 && data != null) {
                MediaProjectionManager mpm =
                        (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
                mp = mpm.getMediaProjection(resultCode, data);
            }
            if (mp != null) {
                scanner = new ScreenScanner(this, mp);
                ProjectionHolder.error("");
            } else {
                ProjectionHolder.error("sem objeto MediaProjection");
            }
        } catch (Throwable e) {
            ProjectionHolder.error(String.valueOf(e.getMessage()));
        }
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
        rootMode = RootShell.hasRoot();
        shizukuMode = !rootMode && ShizukuBridge.available();
        String json = ConfigStore.readAsset(this, "offsets.json");
        NativeBridge.loadConfig(ConfigStore.toNativeConfig(json));

        if (!rootMode && !shizukuMode) {
            setStatus("SEM ROOT — ative o Shizuku (depuração sem fio)");
            return;
        }
        String target = ConfigStore.findRunningTarget();
        int pid = rootMode ? RootShell.pidOf(target.isEmpty() ? ConfigStore.TARGET_PACKAGES[0] : target)
                : ShizukuBridge.pidOf(target.isEmpty() ? ConfigStore.TARGET_PACKAGES[0] : target);
        if (pid > 0) {
            currentPid = pid;
            if (rootMode) NativeBridge.attach(pid);
        }
        if (shizukuMode && scanner == null) {
            setStatus("Shizuku OK — toque INICIAR para liberar captura de tela");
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
        TextView btnCalibrate = root.findViewById(R.id.btnCalibrate);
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
        btnCalibrate.setOnClickListener(v -> beginCalibration());
        btnClose.setOnClickListener(v -> stopSelf());

        btnMinimize.setOnClickListener(v -> {
            minimized = !minimized;
            for (int i = 1; i < panelRoot.getChildCount(); i++) {
                panelRoot.getChildAt(i).setVisibility(minimized ? View.GONE : View.VISIBLE);
            }
            btnMinimize.setText(minimized ? "+" : "—");
        });
    }

    private void beginCalibration() {
        if (scanner == null) {
            setStatus("Calibração precisa do Shizuku + captura ativa");
            return;
        }
        espParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        try { windowManager.updateViewLayout(espView, espParams); } catch (Throwable ignored) {}
        espView.setPicking(true, (x, y) -> {
            boolean ok = scanner.calibrateAt(x, y);
            espParams.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            try { windowManager.updateViewLayout(espView, espParams); } catch (Throwable ignored) {}
            setStatus(ok ? "Cor do inimigo calibrada" : "Toque numa cor mais viva");
        });
        setStatus("Toque em cima de um inimigo para calibrar");
    }

    private void setStatus(String text) {
        String mode = rootMode ? "root" : (shizukuMode ? "shizuku" : "sem permissão");
        String full = text + " | " + mode + " pid=" + currentPid + " alvos=" + targetCount;
        mainHandler.post(() -> {
            if (statusLine != null) statusLine.setText(full);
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
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            float[] espBuf = new float[EspOverlayView.maxTargets() * 6];
            while (running) {
                try {
                    int w = getResources().getDisplayMetrics().widthPixels;
                    int h = getResources().getDisplayMetrics().heightPixels;
                    long now = System.currentTimeMillis();
                    boolean espOn = NativeBridge.getEsp();
                    boolean aimOn = NativeBridge.getAimbot() || NativeBridge.getAimlock();

                    if (rootMode) {
                        String pkg = ConfigStore.findRunningTarget();
                        if (!pkg.isEmpty()) {
                            int pid = RootShell.pidOf(pkg);
                            if (pid > 0 && NativeBridge.status().contains("pid=0")) {
                                NativeBridge.attach(pid);
                                currentPid = pid;
                            }
                        }
                        if (espOn || aimOn) {
                            targetCount = NativeBridge.collectEsp(
                                    espBuf, EspOverlayView.maxTargets(), w, h);
                            mainHandler.post(() -> espView.update(
                                    espOn ? targetCount : 0, NativeBridge.getFov(), espOn, true));
                            if (aimOn && now - lastAimAt >= AIM_INTERVAL_MS) {
                                float[] target = NativeBridge.findAimTarget(w, h);
                                if (target != null) {
                                    RootShell.swipe(w / 2, h / 2,
                                            Math.round(target[0]), Math.round(target[1]), 40);
                                    lastAimAt = now;
                                }
                            }
                        } else {
                            mainHandler.post(() -> espView.update(0, NativeBridge.getFov(), false, true));
                        }
                    } else if (shizukuMode) {
                        if (NativeBridge.getAntiban() && now - lastStatusAt >= STATUS_INTERVAL_MS) {
                            ShizukuBridge.available();
                            String pkg = ConfigStore.findRunningTarget();
                            currentPid = pkg.isEmpty() ? 0 : ShizukuBridge.pidOf(pkg);
                        }
                        if (scanner != null && (espOn || aimOn || NativeBridge.getNoRecoil())) {
                            targetCount = scanner.scan(espBuf, EspOverlayView.maxTargets());
                            final int shown = espOn ? targetCount : 0;
                            mainHandler.post(() -> espView.update(
                                    shown, NativeBridge.getFov(), espOn, true));

                            if (aimOn && targetCount > 0 && now - lastAimAt >= AIM_INTERVAL_MS) {
                                float fovRad = NativeBridge.getFov() * 0.01f * Math.min(w, h);
                                int best = -1;
                                float bestDist = Float.MAX_VALUE;
                                for (int i = 0; i < targetCount; i++) {
                                    int o = i * 6;
                                    float dx = espBuf[o] - w * 0.5f;
                                    float dy = (espBuf[o + 1] - espBuf[o + 3] * 0.55f) - h * 0.5f;
                                    float d = (float) Math.hypot(dx, dy);
                                    if (d <= fovRad && d < bestDist) {
                                        bestDist = d;
                                        best = i;
                                    }
                                }
                                if (best >= 0) {
                                    int o = best * 6;
                                    int tx = Math.round(espBuf[o]);
                                    int ty = Math.round(espBuf[o + 1] - espBuf[o + 3] * 0.55f);
                                    ShizukuBridge.swipe(w / 2, h / 2, tx, ty, 40);
                                    lastAimAt = now;
                                }
                            }
                            if (NativeBridge.getNoRecoil() && now - lastRecoilAt >= RECOIL_INTERVAL_MS
                                    && scanner.lastMuzzleFlash()) {
                                ShizukuBridge.swipe(w / 2, h / 2, w / 2, h / 2 + 30, 30);
                                lastRecoilAt = now;
                            }
                        } else {
                            targetCount = 0;
                            mainHandler.post(() -> espView.update(0, NativeBridge.getFov(), false, true));
                        }
                        if (NativeBridge.getSpeed() && now - lastSprintAt >= SPRINT_INTERVAL_MS) {
                            int jx = (int) (w * 0.16f);
                            ShizukuBridge.swipe(jx, (int) (h * 0.78f), jx, (int) (h * 0.60f), 650);
                            lastSprintAt = now;
                        }
                    } else {
                        mainHandler.post(() -> espView.update(0, NativeBridge.getFov(), false, true));
                    }

                    if (now - lastStatusAt >= STATUS_INTERVAL_MS) {
                        lastStatusAt = now;
                        String label = rootMode ? "root"
                                : (shizukuMode ? (scanner == null
                                        ? ("Shizuku sem captura" +
                                            (ProjectionHolder.lastError().isEmpty()
                                                ? " — toque INICIAR" : " — " + ProjectionHolder.lastError()))
                                        : (scanner.isCalibrated() ? "Shizuku calibrado" : "Shizuku ativo"))
                                        : "sem permissão");
                        setStatus(label);
                    }
                    Thread.sleep(POLL_INTERVAL_MS);
                } catch (InterruptedException e) {
                    break;
                } catch (Throwable ignored) {
                    try { Thread.sleep(120); } catch (InterruptedException e) { break; }
                }
            }
        }, "nyx-esp-loop");
        pollThread.start();
    }

    @Override
    public void onDestroy() {
        running = false;
        if (pollThread != null) pollThread.interrupt();
        if (rootMode) NativeBridge.detach();
        if (scanner != null) {
            try { scanner.close(); } catch (Throwable ignored) {}
            scanner = null;
        }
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
