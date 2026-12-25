package com.homeinventory.app;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.ImageFormat;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.util.Size;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.camera.core.Camera;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.Preview;
import androidx.camera.core.resolutionselector.ResolutionSelector;
import androidx.camera.core.resolutionselector.ResolutionStrategy;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.LifecycleRegistry;

import com.google.common.util.concurrent.ListenableFuture;
import com.homeinventory.app.core.ScanDecoder;

import java.nio.ByteBuffer;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * In-app camera scanner. Decodes barcodes and QR codes locally with ZXing,
 * entirely on-device, and returns the cleaned code to MainActivity.
 */
public class ScannerActivity extends Activity implements LifecycleOwner {
    public static final String EXTRA_CODE = "com.homeinventory.app.extra.SCAN_CODE";
    public static final String EXTRA_FORMAT = "com.homeinventory.app.extra.SCAN_FORMAT";

    private static final String TAG = "HomeInventoryScan";
    private static final int REQUEST_CAMERA_PERMISSION = 2001;
    private static final String PREFS = "scanner";
    private static final String PREF_PERMISSION_REQUESTED = "camera_permission_requested";

    private static final int ACTION_NONE = 0;
    private static final int ACTION_REQUEST = 1;
    private static final int ACTION_SETTINGS = 2;
    private static final int ACTION_RETRY = 3;

    private final LifecycleRegistry lifecycleRegistry = new LifecycleRegistry(this);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ScanDecoder decoder = new ScanDecoder();

    private PreviewView previewView;
    private ScannerOverlayView overlayView;
    private LinearLayout topBar;
    private LinearLayout bottomPanel;
    private LinearLayout permissionPanel;
    private TextView torchButton;
    private TextView permissionTitle;
    private TextView permissionMessage;
    private Button permissionButton;

    private ExecutorService analysisExecutor;
    private ProcessCameraProvider cameraProvider;
    private Camera camera;
    private ImageAnalysis imageAnalysis;
    private byte[] luminanceBuffer;

    private volatile boolean resultDelivered;
    private volatile long lastInvalidCodeAt;
    private boolean cameraStarting;
    private boolean torchOn;
    private int permissionAction = ACTION_NONE;

    @NonNull
    @Override
    public Lifecycle getLifecycle() {
        return lifecycleRegistry;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_scanner);
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE);

        previewView = findViewById(R.id.preview_view);
        overlayView = findViewById(R.id.scanner_overlay);
        topBar = findViewById(R.id.scanner_top);
        bottomPanel = findViewById(R.id.scanner_bottom);
        permissionPanel = findViewById(R.id.permission_panel);
        torchButton = findViewById(R.id.scanner_torch);
        permissionTitle = findViewById(R.id.permission_title);
        permissionMessage = findViewById(R.id.permission_message);
        permissionButton = findViewById(R.id.permission_button);

        analysisExecutor = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "HomeInventoryScan");
            thread.setDaemon(true);
            return thread;
        });

        ImageButton closeButton = findViewById(R.id.scanner_close);
        closeButton.setOnClickListener(view -> finish());
        torchButton.setOnClickListener(view -> toggleTorch());
        permissionButton.setOnClickListener(view -> onPermissionButton());
        overlayView.setVisibility(View.INVISIBLE);
        bottomPanel.setVisibility(View.INVISIBLE);
        torchButton.setVisibility(View.GONE);

        configureWindow();
    }

    private void configureWindow() {
        Window window = getWindow();
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            WindowManager.LayoutParams attrs = window.getAttributes();
            attrs.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            window.setAttributes(attrs);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false);
            window.setStatusBarColor(Color.TRANSPARENT);
            window.setNavigationBarColor(Color.TRANSPARENT);
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                controller.setSystemBarsAppearance(
                        0,
                        WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                                | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
            }
            applyInsets();
        }
    }

    private void applyInsets() {
        final View root = findViewById(R.id.scanner_root);
        final int topL = topBar.getPaddingLeft();
        final int topT = topBar.getPaddingTop();
        final int topR = topBar.getPaddingRight();
        final int topB = topBar.getPaddingBottom();
        final int bottomL = bottomPanel.getPaddingLeft();
        final int bottomT = bottomPanel.getPaddingTop();
        final int bottomR = bottomPanel.getPaddingRight();
        final int bottomB = bottomPanel.getPaddingBottom();
        final int permL = permissionPanel.getPaddingLeft();
        final int permT = permissionPanel.getPaddingTop();
        final int permR = permissionPanel.getPaddingRight();
        final int permB = permissionPanel.getPaddingBottom();

        root.setOnApplyWindowInsetsListener((view, insets) -> {
            Insets bars = insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            topBar.setPadding(topL + bars.left, topT + bars.top, topR + bars.right, topB);
            bottomPanel.setPadding(bottomL + bars.left, bottomT, bottomR + bars.right, bottomB + bars.bottom);
            permissionPanel.setPadding(permL + bars.left, permT + bars.top, permR + bars.right, permB + bars.bottom);
            return WindowInsets.CONSUMED;
        });
        root.requestApplyInsets();
    }

    @Override
    protected void onStart() {
        super.onStart();
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START);
    }

    @Override
    protected void onResume() {
        super.onResume();
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME);
        ensureCameraFlow();
    }

    @Override
    protected void onPause() {
        unbindCamera();
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE);
        super.onPause();
    }

    @Override
    protected void onStop() {
        super.onStop();
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP);
    }

    @Override
    protected void onDestroy() {
        unbindCamera();
        if (analysisExecutor != null) {
            analysisExecutor.shutdownNow();
        }
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY);
        super.onDestroy();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_CAMERA_PERMISSION) {
            ensureCameraFlow();
        }
    }

    // ------------------------------------------------------------------ permission flow
    private boolean hasCameraPermission() {
        return checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
    }

    private SharedPreferences prefs() {
        return getSharedPreferences(PREFS, MODE_PRIVATE);
    }

    private boolean hasCameraHardware() {
        return getPackageManager().hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY);
    }

    private void ensureCameraFlow() {
        if (!hasCameraHardware()) {
            showPanel(R.string.scanner_no_camera_title, R.string.scanner_no_camera_message, 0, ACTION_NONE);
            return;
        }
        if (hasCameraPermission()) {
            hidePermissionPanel();
            startCamera();
            return;
        }
        unbindCamera();
        boolean requestedBefore = prefs().getBoolean(PREF_PERMISSION_REQUESTED, false);
        if (!requestedBefore) {
            prefs().edit().putBoolean(PREF_PERMISSION_REQUESTED, true).apply();
            requestCameraPermission();
            return;
        }
        boolean canAskAgain = shouldShowRequestPermissionRationale(Manifest.permission.CAMERA);
        if (canAskAgain) {
            showPanel(R.string.scanner_permission_title, R.string.scanner_permission_denied_message,
                    R.string.scanner_allow_camera, ACTION_REQUEST);
        } else {
            showPanel(R.string.scanner_permission_title, R.string.scanner_permission_blocked_message,
                    R.string.scanner_open_settings, ACTION_SETTINGS);
        }
    }

    private void requestCameraPermission() {
        requestPermissions(new String[]{Manifest.permission.CAMERA}, REQUEST_CAMERA_PERMISSION);
    }

    private void openAppSettings() {
        try {
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", getPackageName(), null));
            startActivity(intent);
        } catch (Exception exc) {
            Log.e(TAG, "Could not open settings", exc);
        }
    }

    private void onPermissionButton() {
        switch (permissionAction) {
            case ACTION_REQUEST:
                requestCameraPermission();
                break;
            case ACTION_SETTINGS:
                openAppSettings();
                break;
            case ACTION_RETRY:
                ensureCameraFlow();
                break;
            default:
                break;
        }
    }

    private void showPanel(int titleRes, int messageRes, int buttonRes, int action) {
        showCameraUi(false);
        permissionTitle.setText(titleRes);
        permissionMessage.setText(messageRes);
        permissionAction = action;
        if (buttonRes == 0) {
            permissionButton.setVisibility(View.GONE);
        } else {
            permissionButton.setText(buttonRes);
            permissionButton.setVisibility(View.VISIBLE);
        }
        permissionPanel.setVisibility(View.VISIBLE);
        torchButton.setVisibility(View.GONE);
    }

    private void hidePermissionPanel() {
        permissionPanel.setVisibility(View.GONE);
    }

    private void showCameraUi(boolean active) {
        overlayView.setVisibility(active ? View.VISIBLE : View.INVISIBLE);
        bottomPanel.setVisibility(active ? View.VISIBLE : View.INVISIBLE);
        if (active) permissionPanel.setVisibility(View.GONE);
        if (active) overlayView.invalidate();
    }

    // ------------------------------------------------------------------ camera
    private void startCamera() {
        if (camera != null || cameraStarting) return;
        cameraStarting = true;
        ListenableFuture<ProcessCameraProvider> future = ProcessCameraProvider.getInstance(this);
        future.addListener(() -> {
            cameraStarting = false;
            if (camera != null) return;
            if (!hasCameraPermission() || isFinishing()
                    || !lifecycleRegistry.getCurrentState().isAtLeast(Lifecycle.State.RESUMED)) {
                return;
            }
            try {
                ProcessCameraProvider provider = future.get();
                cameraProvider = provider;
                bindCamera(provider);
            } catch (Exception exc) {
                Log.e(TAG, "Camera provider unavailable", exc);
                showPanel(R.string.scanner_camera_error_title, R.string.scanner_camera_error_message,
                        R.string.scanner_try_again, ACTION_RETRY);
            }
        }, command -> mainHandler.post(command));
    }

    private void bindCamera(ProcessCameraProvider provider) {
        try {
            Preview preview = new Preview.Builder().build();
            preview.setSurfaceProvider(previewView.getSurfaceProvider());

            ResolutionSelector selector = new ResolutionSelector.Builder()
                    .setResolutionStrategy(new ResolutionStrategy(
                            new Size(1280, 720),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                    .build();
            ImageAnalysis analysis = new ImageAnalysis.Builder()
                    .setResolutionSelector(selector)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                    .build();
            analysis.setAnalyzer(analysisExecutor, this::analyzeImage);

            CameraSelector cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA;
            if (!provider.hasCamera(cameraSelector)) {
                cameraSelector = CameraSelector.DEFAULT_FRONT_CAMERA;
                if (!provider.hasCamera(cameraSelector)) {
                    analysis.clearAnalyzer();
                    showPanel(R.string.scanner_no_camera_title, R.string.scanner_no_camera_message,
                            0, ACTION_NONE);
                    return;
                }
            }

            provider.unbindAll();
            Camera bound = provider.bindToLifecycle(this, cameraSelector, preview, analysis);
            camera = bound;
            imageAnalysis = analysis;
            torchOn = false;
            updateTorchUi();
            showCameraUi(true);
        } catch (Exception exc) {
            Log.e(TAG, "Could not bind camera", exc);
            showPanel(R.string.scanner_camera_error_title, R.string.scanner_camera_error_message,
                    R.string.scanner_try_again, ACTION_RETRY);
        }
    }

    private void unbindCamera() {
        camera = null;
        torchOn = false;
        cameraStarting = false;
        if (imageAnalysis != null) {
            try {
                imageAnalysis.clearAnalyzer();
            } catch (Exception ignored) {
            }
            imageAnalysis = null;
        }
        if (cameraProvider != null) {
            try {
                cameraProvider.unbindAll();
            } catch (Exception ignored) {
            }
        }
        if (torchButton != null) updateTorchUi();
    }

    private void updateTorchUi() {
        boolean available = camera != null && camera.getCameraInfo().hasFlashUnit();
        torchButton.setVisibility(available ? View.VISIBLE : View.GONE);
        torchButton.setSelected(available && torchOn);
        torchButton.setContentDescription(getString(
                available && torchOn ? R.string.scanner_torch_on : R.string.scanner_torch_off));
    }

    private void toggleTorch() {
        if (camera == null || !camera.getCameraInfo().hasFlashUnit()) return;
        final boolean next = !torchOn;
        ListenableFuture<Void> future = camera.getCameraControl().enableTorch(next);
        future.addListener(() -> {
            try {
                future.get();
                torchOn = next;
            } catch (Exception exc) {
                Log.w(TAG, "Torch toggle failed", exc);
            }
            updateTorchUi();
        }, command -> mainHandler.post(command));
    }

    // ------------------------------------------------------------------ frame analysis
    private byte[] extractLuminance(ImageProxy image, int width, int height) {
        ImageProxy.PlaneProxy plane = image.getPlanes()[0];
        ByteBuffer buffer = plane.getBuffer();
        int rowStride = plane.getRowStride();
        int pixelStride = plane.getPixelStride();
        int size = width * height;
        if (luminanceBuffer == null || luminanceBuffer.length < size) {
            luminanceBuffer = new byte[size];
        }
        byte[] out = luminanceBuffer;
        int limit = buffer.limit();
        if (pixelStride == 1) {
            for (int row = 0; row < height; row++) {
                int src = row * rowStride;
                if (src >= limit) break;
                int count = Math.min(width, limit - src);
                buffer.position(src);
                buffer.get(out, row * width, count);
            }
        } else {
            for (int row = 0; row < height; row++) {
                int src = row * rowStride;
                int dst = row * width;
                for (int col = 0; col < width; col++) {
                    int index = src + col * pixelStride;
                    if (index >= limit) break;
                    out[dst + col] = buffer.get(index);
                }
            }
        }
        return out;
    }

    private void analyzeImage(ImageProxy image) {
        try {
            if (resultDelivered || image.getFormat() != ImageFormat.YUV_420_888) return;
            int width = image.getWidth();
            int height = image.getHeight();
            if (width <= 0 || height <= 0) return;
            byte[] luminance = extractLuminance(image, width, height);
            ScanDecoder.Result result = decoder.decodeLuminance(
                    luminance, width, height, image.getImageInfo().getRotationDegrees());
            if (result == null) return;
            String code = ScanDecoder.clean(result.text);
            if (code.isEmpty()) return;
            if (!ScanDecoder.isValidLength(code)) {
                long now = SystemClock.elapsedRealtime();
                if (now - lastInvalidCodeAt > 2500L) {
                    lastInvalidCodeAt = now;
                    final int length = code.length();
                    mainHandler.post(() -> {
                        if (resultDelivered || isFinishing()) return;
                        Toast.makeText(this,
                                getString(R.string.scanner_code_too_long, length, ScanDecoder.MAX_CODE_LENGTH),
                                Toast.LENGTH_SHORT).show();
                    });
                }
                return;
            }
            final String finalCode = code;
            final String format = result.format;
            mainHandler.post(() -> deliverResult(finalCode, format));
        } catch (Throwable exc) {
            Log.d(TAG, "Skipped camera frame", exc);
        } finally {
            image.close();
        }
    }

    private void deliverResult(String code, String format) {
        if (resultDelivered || isFinishing()) return;
        resultDelivered = true;
        int haptic = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                ? HapticFeedbackConstants.CONFIRM : HapticFeedbackConstants.VIRTUAL_KEY;
        overlayView.performHapticFeedback(haptic);
        Intent data = new Intent();
        data.putExtra(EXTRA_CODE, code);
        data.putExtra(EXTRA_FORMAT, format == null ? "" : format);
        setResult(RESULT_OK, data);
        finish();
    }
}
