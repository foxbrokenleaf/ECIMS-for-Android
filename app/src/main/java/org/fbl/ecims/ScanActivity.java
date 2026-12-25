package org.fbl.ecims;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.ResultPoint;
import com.journeyapps.barcodescanner.BarcodeCallback;
import com.journeyapps.barcodescanner.BarcodeResult;
import com.journeyapps.barcodescanner.BarcodeView;
import com.journeyapps.barcodescanner.DefaultDecoderFactory;

import org.fbl.ecims.api.ApiClient;
import org.fbl.ecims.api.ApiException;
import org.fbl.ecims.databinding.ActivityScanBinding;
import org.fbl.ecims.model.Component;
import org.fbl.ecims.model.StockMovement;
import org.fbl.ecims.model.StockResult;
import org.fbl.ecims.util.ScanPayload;
import org.fbl.ecims.util.Tasks;

import java.util.Arrays;
import java.util.List;

/**
 * 扫码入库页：深色取景框 + 结果卡。
 * 扫到元件 UID → 查询详情 → 显示「入库 +1」；非 UID 内容可转到元件表按关键字搜索。
 */
public class ScanActivity extends BaseActivity {

    public static final String EXTRA_CHANGED = "extra_changed";

    private ActivityScanBinding binding;
    private boolean resumed;
    private boolean scannerReady;
    private boolean permissionRequested;
    private boolean permissionDialogShowing;
    private boolean resultShown;
    private boolean busy;
    private boolean adding;
    private boolean changed;
    private Component component;
    private String scannedText;
    private String scannedUid;

    private final ActivityResultLauncher<String> cameraPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                permissionRequested = true;
                if (granted) {
                    resumeScanning();
                } else {
                    showPermissionDialog();
                }
            });

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!session.isLoggedIn()) {
            goToLogin();
            return;
        }
        binding = ActivityScanBinding.inflate(getLayoutInflater());
        enableEdgeToEdge();
        setContentView(binding.getRoot());
        applyInsets(binding.getRoot(), false);

        binding.btnCancel.setOnClickListener(view -> finish());
        binding.btnRescan.setOnClickListener(view -> rescan());
        binding.btnSearch.setOnClickListener(view -> searchScanned());
        binding.btnAddOne.setOnClickListener(view -> addOne());
    }

    @Override
    protected boolean prefersLightSystemBarIcons() {
        return true;
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        if (hasCameraPermission()) {
            resumeScanning();
        } else if (!permissionRequested) {
            permissionRequested = true;
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA);
        } else if (!permissionDialogShowing) {
            showPermissionDialog();
        }
    }

    @Override
    protected void onPause() {
        resumed = false;
        pauseScanning();
        super.onPause();
    }

    @Override
    public void finish() {
        if (changed) {
            Intent data = new Intent();
            data.putExtra(EXTRA_CHANGED, true);
            setResult(RESULT_OK, data);
        }
        super.finish();
    }

    // ------------------------------------------------------------------ 相机 / 扫码

    private boolean hasCameraPermission() {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void setupScanner() {
        if (scannerReady || binding == null) {
            return;
        }
        try {
            BarcodeView view = binding.barcodeView;
            view.setDecoderFactory(new DefaultDecoderFactory(Arrays.asList(
                    BarcodeFormat.QR_CODE,
                    BarcodeFormat.DATA_MATRIX,
                    BarcodeFormat.CODE_128,
                    BarcodeFormat.CODE_39,
                    BarcodeFormat.EAN_13)));
            view.decodeContinuous(new BarcodeCallback() {
                @Override
                public void barcodeResult(BarcodeResult result) {
                    if (result == null || result.getText() == null) {
                        return;
                    }
                    final String text = result.getText();
                    runOnUiThread(() -> handleScan(text));
                }

                @Override
                public void possibleResultPoints(List<ResultPoint> resultPoints) {
                }
            });
            scannerReady = true;
        } catch (RuntimeException error) {
            toast(getString(R.string.scan_camera_error));
        }
    }

    private void resumeScanning() {
        if (!resumed || binding == null || resultShown || busy || adding
                || !hasCameraPermission()) {
            return;
        }
        setupScanner();
        if (!scannerReady) {
            return;
        }
        try {
            binding.barcodeView.resume();
        } catch (RuntimeException error) {
            toast(getString(R.string.scan_camera_error));
        }
    }

    private void pauseScanning() {
        if (binding == null) {
            return;
        }
        try {
            binding.barcodeView.pause();
        } catch (RuntimeException ignored) {
            // 相机尚未启动或已释放
        }
    }

    private void handleScan(String raw) {
        if (busy || adding || resultShown) {
            return;
        }
        String content = raw == null ? "" : raw.trim();
        if (content.isEmpty()) {
            return;
        }
        busy = true;
        resultShown = true;
        pauseScanning();
        scannedText = content;
        scannedUid = ScanPayload.extractUid(content);
        if (scannedUid == null) {
            showInvalid(content);
            busy = false;
            return;
        }
        showQuerying(scannedUid);

        final ApiClient client = api();
        Tasks.run(() -> client.componentByUid(scannedUid), new Tasks.Callback<Component>() {
            @Override
            public void onSuccess(Component value) {
                busy = false;
                if (!isAlive() || binding == null) {
                    return;
                }
                if (value == null) {
                    showNotFound(scannedUid);
                } else {
                    component = value;
                    showRecognized(value);
                }
            }

            @Override
            public void onError(ApiException error) {
                busy = false;
                if (!isAlive() || binding == null) {
                    return;
                }
                if (handleAuthFailure(error)) {
                    return;
                }
                if (error != null && "not_found".equals(error.getCode())) {
                    showNotFound(scannedUid);
                } else {
                    showLookupError(error);
                }
            }
        });
    }

    private void showQuerying(String uid) {
        binding.resultCard.setVisibility(View.VISIBLE);
        binding.tvResultLabel.setText(R.string.scan_processing);
        binding.tvResultName.setText(uid);
        binding.tvResultSub.setText("");
        binding.btnAddOne.setVisibility(View.GONE);
        // 查询期间不能重新扫描，避免旧请求回写覆盖新一次扫码结果
        binding.btnRescan.setVisibility(View.GONE);
        binding.btnSearch.setVisibility(View.GONE);
    }

    private void showRecognized(Component value) {
        binding.resultCard.setVisibility(View.VISIBLE);
        binding.tvResultLabel.setText(R.string.scan_recognized);
        String title = value.name == null || value.name.trim().isEmpty()
                ? value.modelNumber : value.name;
        binding.tvResultName.setText(title == null ? "" : title);
        binding.tvResultSub.setText(buildSubtitle(value));
        binding.btnAddOne.setVisibility(View.VISIBLE);
        binding.btnAddOne.setText(R.string.scan_add_one);
        binding.btnAddOne.setEnabled(true);
        binding.btnRescan.setVisibility(View.VISIBLE);
        binding.btnSearch.setVisibility(View.GONE);
    }

    private void showNotFound(String uid) {
        binding.resultCard.setVisibility(View.VISIBLE);
        binding.tvResultLabel.setText(R.string.scan_not_found_title);
        binding.tvResultName.setText(getString(R.string.scan_not_found_sub, uid));
        binding.tvResultSub.setText("");
        binding.btnAddOne.setVisibility(View.GONE);
        binding.btnRescan.setVisibility(View.VISIBLE);
        binding.btnSearch.setVisibility(View.GONE);
    }

    private void showLookupError(ApiException error) {
        binding.resultCard.setVisibility(View.VISIBLE);
        binding.tvResultLabel.setText(R.string.scan_query_failed);
        binding.tvResultName.setText(error == null
                ? getString(R.string.error_generic) : error.userMessage());
        binding.tvResultSub.setText("");
        binding.btnAddOne.setVisibility(View.GONE);
        binding.btnRescan.setVisibility(View.VISIBLE);
        binding.btnSearch.setVisibility(View.GONE);
    }

    private void showInvalid(String content) {
        binding.resultCard.setVisibility(View.VISIBLE);
        binding.tvResultLabel.setText(R.string.scan_invalid_title);
        binding.tvResultName.setText(content);
        binding.tvResultSub.setText(R.string.scan_invalid_sub);
        binding.btnAddOne.setVisibility(View.GONE);
        binding.btnRescan.setVisibility(View.VISIBLE);
        binding.btnSearch.setVisibility(View.VISIBLE);
    }

    private void rescan() {
        if (busy || adding) {
            return;
        }
        binding.resultCard.setVisibility(View.GONE);
        binding.btnAddOne.setVisibility(View.GONE);
        binding.btnRescan.setVisibility(View.GONE);
        binding.btnSearch.setVisibility(View.GONE);
        component = null;
        scannedText = null;
        scannedUid = null;
        resultShown = false;
        busy = false;
        adding = false;
        binding.btnRescan.setEnabled(true);
        resumeScanning();
    }

    private void searchScanned() {
        if (scannedText == null || scannedText.trim().isEmpty()) {
            return;
        }
        startActivity(MainActivity.searchIntent(this, scannedText.trim()));
        finish();
    }

    // ------------------------------------------------------------------ 入库 +1

    private void addOne() {
        if (adding || component == null || binding == null) {
            return;
        }
        adding = true;
        binding.btnAddOne.setEnabled(false);
        binding.btnAddOne.setText(R.string.scan_adding);
        binding.btnRescan.setEnabled(false);
        final Component current = component;
        final StockMovement movement = new StockMovement(
                StockMovement.TYPE_IN,
                1,
                current.referencePrice,
                current.batchNumber,
                current.storageLocation,
                getString(R.string.scan_remark));
        final ApiClient client = api();
        Tasks.run(() -> client.registerStock(current.id, movement),
                new Tasks.Callback<StockResult>() {
                    @Override
                    public void onSuccess(StockResult result) {
                        adding = false;
                        if (!isAlive() || binding == null) {
                            return;
                        }
                        if (result != null && result.component != null) {
                            component = result.component;
                        } else {
                            current.stockQuantity += 1;
                            component = current;
                        }
                        changed = true;
                        binding.tvResultSub.setText(buildSubtitle(component));
                        binding.btnAddOne.setText(R.string.scan_add_one);
                        binding.btnAddOne.setEnabled(true);
                        binding.btnRescan.setEnabled(true);
                        toast(getString(R.string.scan_added_format,
                                component.stockQuantity, component.unitOrEmpty()));
                    }

                    @Override
                    public void onError(ApiException error) {
                        adding = false;
                        if (!isAlive() || binding == null) {
                            return;
                        }
                        binding.btnAddOne.setText(R.string.scan_add_one);
                        binding.btnAddOne.setEnabled(true);
                        binding.btnRescan.setEnabled(true);
                        if (handleAuthFailure(error)) {
                            return;
                        }
                        showError(error, ScanActivity.this::addOne);
                    }
                });
    }

    private String buildSubtitle(Component value) {
        StringBuilder builder = new StringBuilder();
        appendPart(builder, value.pkg);
        appendPart(builder, value.value);
        appendPart(builder, value.tolerance);
        if (builder.length() == 0) {
            appendPart(builder, value.modelNumber);
        }
        String stock = getString(R.string.scan_stock_format,
                value.stockQuantity, value.unitOrEmpty());
        if (builder.length() > 0) {
            builder.append(" · ");
        }
        builder.append(stock);
        return builder.toString();
    }

    private static void appendPart(StringBuilder builder, String value) {
        if (value == null || value.trim().isEmpty()) {
            return;
        }
        if (builder.length() > 0) {
            builder.append(" · ");
        }
        builder.append(value.trim());
    }

    // ------------------------------------------------------------------ 权限

    private void showPermissionDialog() {
        if (isFinishing() || binding == null || permissionDialogShowing) {
            return;
        }
        permissionDialogShowing = true;
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.scan_camera_permission)
                .setMessage(R.string.scan_permission_message)
                .setCancelable(false)
                .setPositiveButton(R.string.scan_open_settings,
                        (dialog, which) -> openAppSettings())
                .setNegativeButton(R.string.scan_cancel, (dialog, which) -> finish())
                .setOnDismissListener(dialog -> permissionDialogShowing = false)
                .show();
    }

    private void openAppSettings() {
        try {
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            intent.setData(Uri.fromParts("package", getPackageName(), null));
            startActivity(intent);
        } catch (Exception error) {
            toast(getString(R.string.scan_camera_error));
        }
    }
}
