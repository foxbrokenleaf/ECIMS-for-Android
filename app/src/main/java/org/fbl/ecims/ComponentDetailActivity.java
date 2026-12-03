package org.fbl.ecims;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.gson.Gson;
import com.google.gson.JsonSyntaxException;

import org.fbl.ecims.api.ApiException;
import org.fbl.ecims.databinding.ActivityDetailBinding;
import org.fbl.ecims.databinding.ItemMetaRowBinding;
import org.fbl.ecims.model.Component;
import org.fbl.ecims.model.LabelTemplate;
import org.fbl.ecims.model.Page;
import org.fbl.ecims.model.PrintRequest;
import org.fbl.ecims.model.PrintResult;
import org.fbl.ecims.model.PrinterSet;
import org.fbl.ecims.model.StockMovement;
import org.fbl.ecims.model.StockRecord;
import org.fbl.ecims.model.StockResult;
import org.fbl.ecims.ui.LabelPrintDialog;
import org.fbl.ecims.ui.StockMovementDialog;
import org.fbl.ecims.ui.StockRecordAdapter;
import org.fbl.ecims.util.Format;
import org.fbl.ecims.util.Tasks;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 元件详情：完整参数、库存、最近流水，以及入库/出库/盘点/退料入口。
 * 从列表或扫码进入时直接使用传入的元件对象渲染，流水单独分页加载。
 */
public class ComponentDetailActivity extends BaseActivity
        implements StockMovementDialog.Host, LabelPrintDialog.Host {

    private static final String EXTRA_COMPONENT = "extra_component";
    private static final String EXTRA_COMPONENT_ID = "extra_component_id";
    private static final int RECORD_PAGE_SIZE = 20;

    /** 返回列表时回写的元件 JSON，用于同步最新库存。 */
    public static final String RESULT_COMPONENT = "result_component";

    /** 元件已被删除（列表需要移除该行）。 */
    public static final String RESULT_DELETED = "result_deleted";

    private final Gson gson = new Gson();
    private final List<StockRecord> records = new ArrayList<>();

    private ActivityDetailBinding binding;
    private StockRecordAdapter recordsAdapter;
    private Component component;

    private int recordsPage;
    private int recordsPages = 1;
    private boolean loadingRecords;
    private boolean deleted;

    private final ActivityResultLauncher<android.content.Intent> editLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == RESULT_OK) {
                    loadComponent(false);
                }
            });

    public static Intent intent(Context context, Component component) {
        Intent intent = new Intent(context, ComponentDetailActivity.class);
        intent.putExtra(EXTRA_COMPONENT, new Gson().toJson(component));
        intent.putExtra(EXTRA_COMPONENT_ID, component == null ? 0L : component.id);
        return intent;
    }

    public static Intent intentForId(Context context, long componentId) {
        Intent intent = new Intent(context, ComponentDetailActivity.class);
        intent.putExtra(EXTRA_COMPONENT_ID, componentId);
        return intent;
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!session.isLoggedIn()) {
            goToLogin();
            return;
        }
        binding = ActivityDetailBinding.inflate(getLayoutInflater());
        enableEdgeToEdge();
        setContentView(binding.getRoot());
        applyInsets(binding.getRoot(), false);

        binding.toolbar.setNavigationOnClickListener(view -> finish());
        binding.toolbar.inflateMenu(R.menu.menu_detail);
        binding.toolbar.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == R.id.action_refresh) {
                loadComponent(true);
                return true;
            }
            if (id == R.id.action_edit) {
                editLauncher.launch(ComponentEditActivity.editIntent(this, componentId()));
                return true;
            }
            if (id == R.id.action_print_label) {
                printLabel();
                return true;
            }
            if (id == R.id.action_preview_label) {
                startActivity(LabelPreviewActivity.intent(this, componentId(), null));
                return true;
            }
            if (id == R.id.action_delete) {
                confirmDelete();
                return true;
            }
            return false;
        });

        recordsAdapter = new StockRecordAdapter(this::showRecordDetail);
        binding.rvRecords.setLayoutManager(new LinearLayoutManager(this));
        binding.rvRecords.setAdapter(recordsAdapter);

        binding.btnIn.setOnClickListener(view -> openMovement(StockMovement.TYPE_IN));
        binding.btnOut.setOnClickListener(view -> openMovement(StockMovement.TYPE_OUT));
        binding.btnAdjust.setOnClickListener(view -> openMovement(StockMovement.TYPE_ADJUST));
        binding.btnReturn.setOnClickListener(view -> openMovement(StockMovement.TYPE_RETURN));
        binding.btnMoreRecords.setOnClickListener(view -> loadRecords(false));
        binding.tvUid.setOnClickListener(view -> copyUid());
        binding.btnDatasheet.setOnClickListener(view ->
                openUrl(component == null ? null : component.datasheetUrl));
        binding.btnImage.setOnClickListener(view ->
                openUrl(component == null ? null : component.imageUrl));

        Component preloaded = parseIntent();
        if (preloaded != null) {
            component = preloaded;
            render();
            loadRecords(true);
            // 列表里的数据可能是旧的（别人刚审批/登记过），静默同步一次最新库存
            refreshQuietly();
        } else {
            loadComponent(true);
        }
    }

    @Override
    public void finish() {
        if (component != null) {
            Intent data = new Intent();
            data.putExtra(RESULT_COMPONENT, gson.toJson(component));
            if (deleted) {
                data.putExtra(RESULT_DELETED, true);
            }
            setResult(RESULT_OK, data);
        }
        super.finish();
    }

    private Component parseIntent() {
        String json = getIntent().getStringExtra(EXTRA_COMPONENT);
        if (json == null) {
            return null;
        }
        try {
            Component parsed = gson.fromJson(json, Component.class);
            return parsed != null && parsed.id > 0 ? parsed : null;
        } catch (JsonSyntaxException e) {
            return null;
        }
    }

    private long componentId() {
        if (component != null && component.id > 0) {
            return component.id;
        }
        return getIntent().getLongExtra(EXTRA_COMPONENT_ID, 0L);
    }

    private void loadComponent(final boolean showSpinner) {
        final long id = componentId();
        if (id <= 0) {
            toast(getString(R.string.error_generic));
            return;
        }
        if (showSpinner) {
            binding.progressBar.setVisibility(View.VISIBLE);
        }
        Tasks.run(() -> api().component(id), new Tasks.Callback<Component>() {
            @Override
            public void onSuccess(Component value) {
                if (!isAlive()) {
                    return;
                }
                binding.progressBar.setVisibility(View.GONE);
                if (value == null) {
                    showError(ApiException.network(getString(R.string.error_generic)),
                            () -> loadComponent(true));
                    return;
                }
                component = value;
                render();
                loadRecords(true);
            }

            @Override
            public void onError(ApiException error) {
                if (!isAlive()) {
                    return;
                }
                binding.progressBar.setVisibility(View.GONE);
                if (handleAuthFailure(error)) {
                    return;
                }
                showError(error, () -> loadComponent(true));
            }
        });
    }

    // ------------------------------------------------------------------ 渲染

    private void render() {
        if (component == null) {
            return;
        }
        binding.progressBar.setVisibility(View.GONE);
        binding.scrollView.setVisibility(View.VISIBLE);

        binding.tvName.setText(Format.text(component.name));
        binding.tvModel.setText(buildModelLine());

        setChipText(binding.chipMount, component.mountTypeDisplay);
        setChipText(binding.chipCategory, component.categoryPath());
        binding.chipLowStock.setVisibility(component.lowStock ? View.VISIBLE : View.GONE);
        binding.chipInactive.setVisibility(component.active ? View.GONE : View.VISIBLE);

        binding.tvStockNumber.setText(String.valueOf(component.stockQuantity));
        binding.tvStockUnit.setText(component.unitOrEmpty());
        binding.tvStockNumber.setTextColor(ContextCompat.getColor(this,
                component.lowStock ? R.color.stock_out : R.color.brand_primary));

        renderStockMeta();
        renderSpecs();
        renderLinks();
        renderFooter();
    }

    private String buildModelLine() {
        StringBuilder builder = new StringBuilder();
        appendPart(builder, component.modelNumber);
        appendPart(builder, component.manufacturer);
        return builder.length() == 0 ? Format.EMPTY : builder.toString();
    }

    private void setChipText(com.google.android.material.chip.Chip chip, String value) {
        if (value == null || value.trim().isEmpty()) {
            chip.setVisibility(View.GONE);
        } else {
            chip.setVisibility(View.VISIBLE);
            chip.setText(value.trim());
        }
    }

    private void renderStockMeta() {
        binding.containerStockMeta.removeAllViews();
        addRow(binding.containerStockMeta, getString(R.string.meta_safety_stock),
                component.safetyStock + " " + component.unitOrEmpty());
        addRow(binding.containerStockMeta, getString(R.string.meta_location), component.storageLocation);
        addRow(binding.containerStockMeta, getString(R.string.meta_batch), component.batchNumber);
        addRow(binding.containerStockMeta, getString(R.string.meta_supplier), component.supplier);
        if (component.referencePrice != null && !component.referencePrice.trim().isEmpty()) {
            addRow(binding.containerStockMeta, getString(R.string.meta_price),
                    Format.money(component.referencePrice));
        }
    }

    private void renderSpecs() {
        binding.containerSpecs.removeAllViews();
        addRow(binding.containerSpecs, getString(R.string.meta_model), component.modelNumber);
        addRow(binding.containerSpecs, getString(R.string.meta_package), component.pkg);
        addRow(binding.containerSpecs, getString(R.string.meta_mount), component.mountTypeDisplay);
        addRow(binding.containerSpecs, getString(R.string.meta_value), component.value);
        addRow(binding.containerSpecs, getString(R.string.meta_tolerance), component.tolerance);
        addRow(binding.containerSpecs, getString(R.string.meta_voltage), component.voltageRating);
        addRow(binding.containerSpecs, getString(R.string.meta_power), component.powerRating);
        addRow(binding.containerSpecs, getString(R.string.meta_manufacturer), component.manufacturer);
        addRow(binding.containerSpecs, getString(R.string.meta_category), component.categoryPath());
        if (component.extraSpecs != null) {
            for (Map.Entry<String, String> entry : component.extraSpecs.entrySet()) {
                addRow(binding.containerSpecs, entry.getKey(), entry.getValue());
            }
        }

        if (component.description == null || component.description.trim().isEmpty()) {
            binding.tvDescription.setVisibility(View.GONE);
        } else {
            binding.tvDescription.setVisibility(View.VISIBLE);
            binding.tvDescription.setText(component.description);
        }
    }

    private void renderLinks() {
        binding.btnDatasheet.setVisibility(hasText(component.datasheetUrl)
                ? View.VISIBLE : View.GONE);
        binding.btnImage.setVisibility(hasText(component.imageUrl) ? View.VISIBLE : View.GONE);
    }

    private void renderFooter() {
        binding.tvUid.setText(getString(R.string.meta_uid) + "：" + Format.text(component.uid));

        StringBuilder audit = new StringBuilder();
        if (hasText(component.createdBy)) {
            audit.append(getString(R.string.meta_created_by)).append("：")
                    .append(component.createdBy).append('\n');
        }
        audit.append(getString(R.string.meta_created)).append("：")
                .append(Format.dateTime(component.createdAt));
        if (hasText(component.updatedAt)) {
            audit.append('\n').append(getString(R.string.meta_updated)).append("：")
                    .append(Format.dateTime(component.updatedAt));
        }
        binding.tvAudit.setText(audit.toString());
    }

    private void addRow(LinearLayout container, String label, String value) {
        if (label == null || label.trim().isEmpty() || !hasText(value)) {
            return;
        }
        ItemMetaRowBinding row = ItemMetaRowBinding.inflate(getLayoutInflater(), container, false);
        row.tvLabel.setText(label.trim());
        row.tvValue.setText(value.trim());
        container.addView(row.getRoot());
    }

    private static boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    // ------------------------------------------------------------------ 流水

    private void loadRecords(final boolean reset) {
        final long id = componentId();
        if (id <= 0 || loadingRecords) {
            return;
        }
        loadingRecords = true;
        binding.btnMoreRecords.setEnabled(false);
        final int targetPage = reset ? 1 : recordsPage + 1;
        Tasks.run(() -> api().stockRecords(id, targetPage, RECORD_PAGE_SIZE),
                new Tasks.Callback<Page<StockRecord>>() {
                    @Override
                    public void onSuccess(Page<StockRecord> result) {
                        loadingRecords = false;
                        if (!isAlive()) {
                            return;
                        }
                        binding.btnMoreRecords.setEnabled(true);
                        recordsPage = result.page;
                        recordsPages = Math.max(result.pages, 1);
                        if (reset) {
                            records.clear();
                        }
                        if (result.results != null) {
                            records.addAll(result.results);
                        }
                        recordsAdapter.submit(records);
                        binding.tvRecordsCount.setText(
                                getString(R.string.records_count_format, result.count));
                        binding.tvNoRecords.setVisibility(records.isEmpty()
                                ? View.VISIBLE : View.GONE);
                        binding.btnMoreRecords.setVisibility(recordsPage < recordsPages
                                ? View.VISIBLE : View.GONE);
                    }

                    @Override
                    public void onError(ApiException error) {
                        loadingRecords = false;
                        if (!isAlive()) {
                            return;
                        }
                        binding.btnMoreRecords.setEnabled(true);
                        if (handleAuthFailure(error)) {
                            return;
                        }
                        showError(error, () -> loadRecords(reset));
                    }
                });
    }

    private void showRecordDetail(StockRecord record) {
        if (record == null) {
            return;
        }
        String unit = component == null ? "" : component.unitOrEmpty();
        StringBuilder detail = new StringBuilder();
        appendLine(detail, getString(R.string.record_field_type), record.typeLabel());
        appendLine(detail, getString(R.string.record_field_quantity), Format.signed(record.quantity));
        appendLine(detail, getString(R.string.record_field_after),
                record.quantityAfter + (unit.isEmpty() ? "" : " " + unit));
        if (hasText(record.unitPrice)) {
            appendLine(detail, getString(R.string.meta_price), Format.money(record.unitPrice));
        }
        appendLine(detail, getString(R.string.meta_batch), record.batchNumber);
        appendLine(detail, getString(R.string.meta_location), record.storageLocation);
        appendLine(detail, getString(R.string.record_field_operator), record.operator);
        appendLine(detail, getString(R.string.record_field_time), Format.dateTime(record.createdAt));
        appendLine(detail, getString(R.string.record_field_remark), record.remark);

        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.records_detail_title)
                .setMessage(detail.toString().trim())
                .setPositiveButton(R.string.action_ok, null)
                .show();
    }

    private static void appendLine(StringBuilder builder, String label, String value) {
        if (!hasText(value)) {
            return;
        }
        builder.append(label).append("：").append(value.trim()).append('\n');
    }

    // ------------------------------------------------------------------ 出入库

    private void openMovement(String type) {
        if (component == null) {
            toast(getString(R.string.error_generic));
            return;
        }
        StockMovementDialog.newInstance(component, type)
                .show(getSupportFragmentManager(), StockMovementDialog.TAG);
    }

    @Override
    public void submitStockMovement(StockMovement movement, StockMovementDialog.Callback callback) {
        if (component == null) {
            callback.onError(ApiException.network(getString(R.string.error_generic)));
            return;
        }
        final long id = component.id;
        Tasks.run(() -> api().registerStock(id, movement), new Tasks.Callback<StockResult>() {
            @Override
            public void onSuccess(StockResult result) {
                if (!isAlive()) {
                    return;
                }
                if (result != null && result.component != null) {
                    component = result.component;
                }
                render();
                loadRecords(true);
                callback.onSuccess(result);
                if (component != null) {
                    showMessage(getString(R.string.movement_success_format,
                            component.stockQuantity, component.unitOrEmpty()), null, null);
                }
            }

            @Override
            public void onError(ApiException error) {
                if (!isAlive()) {
                    return;
                }
                if (handleAuthFailure(error)) {
                    return;
                }
                if ("insufficient_stock".equals(error.getCode())) {
                    // 库存被并发修改，先同步最新数量再让用户重试
                    refreshQuietly();
                }
                callback.onError(error);
            }
        });
    }

    private void refreshQuietly() {
        final long id = componentId();
        if (id <= 0) {
            return;
        }
        Tasks.run(() -> api().component(id), new Tasks.Callback<Component>() {
            @Override
            public void onSuccess(Component value) {
                if (!isAlive() || value == null) {
                    return;
                }
                component = value;
                render();
            }

            @Override
            public void onError(ApiException error) {
                // 静默刷新失败不打断当前操作
            }
        });
    }

    // ------------------------------------------------------------------ 标签

    private void printLabel() {
        if (component == null) {
            toast(getString(R.string.error_generic));
            return;
        }
        LabelPrintDialog.show(getSupportFragmentManager(), component);
    }

    @Override
    public void requestLabelOptions(LabelPrintDialog.OptionsCallback callback) {
        Tasks.run(() -> new LabelPrintDialog.Options(api().printers(), api().labelTemplates(true)),
                new Tasks.Callback<LabelPrintDialog.Options>() {
                    @Override
                    public void onSuccess(LabelPrintDialog.Options value) {
                        if (!isAlive()) {
                            return;
                        }
                        callback.onReady(value.printers, value.templates);
                    }

                    @Override
                    public void onError(ApiException error) {
                        if (!isAlive()) {
                            return;
                        }
                        handleAuthFailure(error);
                        callback.onFailed(error);
                    }
                });
    }

    @Override
    public void requestLabelPrint(PrintRequest request, LabelPrintDialog.PrintCallback callback) {
        Tasks.run(() -> api().printLabels(request), new Tasks.Callback<PrintResult>() {
            @Override
            public void onSuccess(PrintResult result) {
                if (!isAlive()) {
                    return;
                }
                callback.onSuccess(result);
                showPrintResult(result);
            }

            @Override
            public void onError(ApiException error) {
                if (!isAlive()) {
                    return;
                }
                if (handleAuthFailure(error)) {
                    return;
                }
                callback.onFailed(error);
            }
        });
    }

    private void showPrintResult(PrintResult result) {
        if (result == null) {
            return;
        }
        String title = result.ok
                ? getString(R.string.label_print_ok) : getString(R.string.label_print_failed);
        new MaterialAlertDialogBuilder(this)
                .setTitle(title)
                .setMessage(result.message == null ? "" : result.message)
                .setPositiveButton(R.string.action_ok, null)
                .show();
    }

    // ------------------------------------------------------------------ 停用

    private void confirmDelete() {
        if (component == null) {
            return;
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.component_delete_title)
                .setMessage(R.string.component_delete_message)
                .setPositiveButton(R.string.action_delete, (dialog, which) -> deleteComponent())
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    private void deleteComponent() {
        final long id = componentId();
        if (id <= 0) {
            return;
        }
        binding.progressBar.setVisibility(View.VISIBLE);
        Tasks.run(() -> {
            api().deleteComponent(id);
            return Boolean.TRUE;
        }, new Tasks.Callback<Boolean>() {
            @Override
            public void onSuccess(Boolean value) {
                if (!isAlive()) {
                    return;
                }
                binding.progressBar.setVisibility(View.GONE);
                deleted = true;
                toast(getString(R.string.component_deleted));
                finish();
            }

            @Override
            public void onError(ApiException error) {
                if (!isAlive()) {
                    return;
                }
                binding.progressBar.setVisibility(View.GONE);
                if (handleAuthFailure(error)) {
                    return;
                }
                showError(error, () -> deleteComponent());
            }
        });
    }

    // ------------------------------------------------------------------ 工具

    private void copyUid() {
        if (component == null || !hasText(component.uid)) {
            return;
        }
        ClipboardManager manager = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (manager == null) {
            return;
        }
        manager.setPrimaryClip(ClipData.newPlainText(getString(R.string.meta_uid), component.uid));
        toast(getString(R.string.uid_copied));
    }

    private void openUrl(String url) {
        if (!hasText(url)) {
            return;
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url.trim())));
        } catch (Exception e) {
            toast(getString(R.string.link_open_failed));
        }
    }

    private static void appendPart(StringBuilder builder, String value) {
        if (!hasText(value)) {
            return;
        }
        if (builder.length() > 0) {
            builder.append(" · ");
        }
        builder.append(value.trim());
    }
}
