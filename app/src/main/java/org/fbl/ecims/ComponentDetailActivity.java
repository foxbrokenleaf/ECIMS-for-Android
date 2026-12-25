package org.fbl.ecims;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;
import android.widget.LinearLayout;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.PopupMenu;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.gson.Gson;
import com.google.gson.JsonElement;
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
import org.fbl.ecims.ui.TabBar;
import org.fbl.ecims.util.Format;
import org.fbl.ecims.util.Tasks;
import org.fbl.ecims.util.ThemeColors;

import java.util.List;
import java.util.Map;

/**
 * 元件详情：标题区 + 2×3 信息格 + 备注 + 出库/入库按钮，
 * 下方保留完整参数、库存流水、UID 与审计信息。
 * 编辑/打印/预览/盘点/退料/删除放在右上角更多菜单。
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
    private final java.util.ArrayList<StockRecord> records = new java.util.ArrayList<>();

    private ActivityDetailBinding binding;
    private StockRecordAdapter recordsAdapter;
    private Component component;

    private int recordsPage;
    private int recordsPages = 1;
    private boolean loadingRecords;
    private boolean deleted;

    private final ActivityResultLauncher<Intent> editLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == RESULT_OK) {
                    loadComponent(false);
                }
            });

    public static Intent intent(android.content.Context context, Component component) {
        Intent intent = new Intent(context, ComponentDetailActivity.class);
        intent.putExtra(EXTRA_COMPONENT, new Gson().toJson(component));
        intent.putExtra(EXTRA_COMPONENT_ID, component == null ? 0L : component.id);
        return intent;
    }

    public static Intent intentForId(android.content.Context context, long componentId) {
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
        TabBar.bindExternal(this, binding.getRoot(), TabBar.HOME);

        binding.btnBack.setOnClickListener(view -> finish());
        binding.btnMore.setOnClickListener(view -> showMoreMenu());

        recordsAdapter = new StockRecordAdapter(this::showRecordDetail);
        binding.rvRecords.setLayoutManager(new LinearLayoutManager(this));
        binding.rvRecords.setAdapter(recordsAdapter);

        binding.btnIn100.setOnClickListener(view ->
                openMovement(StockMovement.TYPE_IN, 100));
        binding.btnOut.setOnClickListener(view -> openMovement(StockMovement.TYPE_OUT));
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

    private void showMoreMenu() {
        PopupMenu popup = new PopupMenu(this, binding.btnMore);
        popup.inflate(R.menu.menu_detail);
        popup.setOnMenuItemClickListener(this::onMenuItemClick);
        popup.show();
    }

    private boolean onMenuItemClick(MenuItem item) {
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
        if (id == R.id.action_adjust) {
            openMovement(StockMovement.TYPE_ADJUST);
            return true;
        }
        if (id == R.id.action_return) {
            openMovement(StockMovement.TYPE_RETURN);
            return true;
        }
        if (id == R.id.action_delete) {
            confirmDelete();
            return true;
        }
        return false;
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

        binding.tvName.setText(titleOf(component));
        binding.tvModel.setText(buildSpecLine());

        String status = bindStatus();
        binding.tvInfoStock.setText(getString(R.string.detail_stock_value_format,
                component.stockQuantity, component.unitOrEmpty()));
        binding.tvInfoLocation.setText(Format.text(component.storageLocation));
        binding.tvInfoCode.setText(Format.text(component.modelNumber));
        binding.tvInfoUpdated.setText(Format.shortDateTime(component.updatedAt));
        binding.tvInfoSafety.setText(getString(R.string.detail_stock_value_format,
                component.safetyStock, component.unitOrEmpty()));
        binding.tvInfoStatus.setText(status);

        if (component.description == null || component.description.trim().isEmpty()) {
            binding.noteContainer.setVisibility(View.GONE);
        } else {
            binding.noteContainer.setVisibility(View.VISIBLE);
            binding.tvDescription.setText(component.description.trim());
        }

        renderSpecs();
        renderLinks();
        renderFooter();
    }

    private String bindStatus() {
        String label;
        int background;
        int color;
        if (!component.active) {
            label = getString(R.string.inactive_badge);
            background = R.drawable.bg_pill_out;
            color = ThemeColors.outFg(this);
        } else if (component.stockQuantity <= 0) {
            label = getString(R.string.status_out);
            background = R.drawable.bg_pill_out;
            color = ThemeColors.outFg(this);
        } else if (component.lowStock) {
            label = getString(R.string.status_low);
            background = R.drawable.bg_pill_low;
            color = ThemeColors.lowFg(this);
        } else {
            label = getString(R.string.status_ok);
            background = R.drawable.bg_pill_ok;
            color = ThemeColors.okFg(this);
        }
        binding.tvStatus.setText(label);
        binding.tvStatus.setBackgroundResource(background);
        binding.tvStatus.setTextColor(color);
        return label;
    }

    private static String titleOf(Component component) {
        if (component.name != null && !component.name.trim().isEmpty()) {
            return component.name.trim();
        }
        if (component.modelNumber != null && !component.modelNumber.trim().isEmpty()) {
            return component.modelNumber.trim();
        }
        return Format.EMPTY;
    }

    /** 标题下的规格行：型号 · 品类 · 封装 · 参数值 · 精度 · 安装方式（只显示有内容的）。 */
    private String buildSpecLine() {
        StringBuilder builder = new StringBuilder();
        appendPart(builder, component.modelNumber);
        appendPart(builder, component.categoryPath());
        appendPart(builder, component.pkg);
        appendPart(builder, component.value);
        appendPart(builder, component.tolerance);
        appendPart(builder, component.mountTypeDisplay);
        if (builder.length() == 0) {
            appendPart(builder, component.manufacturer);
        }
        return builder.length() == 0 ? Format.EMPTY : builder.toString();
    }

    private void renderSpecs() {
        binding.containerSpecs.removeAllViews();
        addRow(binding.containerSpecs, getString(R.string.meta_model), component.modelNumber);
        addRow(binding.containerSpecs, getString(R.string.meta_category), component.categoryPath());
        addRow(binding.containerSpecs, getString(R.string.meta_package), component.pkg);
        addRow(binding.containerSpecs, getString(R.string.meta_mount), component.mountTypeDisplay);
        addRow(binding.containerSpecs, getString(R.string.meta_value), component.value);
        addRow(binding.containerSpecs, getString(R.string.meta_tolerance), component.tolerance);
        addRow(binding.containerSpecs, getString(R.string.meta_voltage), component.voltageRating);
        addRow(binding.containerSpecs, getString(R.string.meta_power), component.powerRating);
        addRow(binding.containerSpecs, getString(R.string.meta_manufacturer), component.manufacturer);
        addRow(binding.containerSpecs, getString(R.string.meta_batch), component.batchNumber);
        addRow(binding.containerSpecs, getString(R.string.meta_supplier), component.supplier);
        if (component.referencePrice != null && !component.referencePrice.trim().isEmpty()) {
            addRow(binding.containerSpecs, getString(R.string.meta_price),
                    Format.money(component.referencePrice));
        }
        if (component.extraSpecs != null) {
            renderExtraSpecs();
        }
    }

    /**
     * 扩展参数兼容对象 / 数组 / 标量：对象按键逐行展示，数组值用「、」连接，
     * 嵌套对象保留紧凑 JSON；接口返回的原始数据不会被丢弃。
     */
    private void renderExtraSpecs() {
        if (component.extraSpecs == null || component.extraSpecs.isJsonNull()) {
            return;
        }
        if (component.extraSpecs.isJsonObject()) {
            for (Map.Entry<String, JsonElement> entry
                    : component.extraSpecs.getAsJsonObject().entrySet()) {
                addRow(binding.containerSpecs, entry.getKey(),
                        formatExtraValue(entry.getValue()));
            }
            return;
        }
        addRow(binding.containerSpecs, getString(R.string.meta_extra_specs),
                component.extraSpecs.toString());
    }

    private static String formatExtraValue(JsonElement value) {
        if (value == null || value.isJsonNull()) {
            return "";
        }
        if (value.isJsonPrimitive()) {
            return value.getAsString();
        }
        if (value.isJsonArray()) {
            StringBuilder builder = new StringBuilder();
            for (JsonElement item : value.getAsJsonArray()) {
                String text = formatExtraValue(item);
                if (text == null || text.trim().isEmpty()) {
                    continue;
                }
                if (builder.length() > 0) {
                    builder.append("、");
                }
                builder.append(text);
            }
            return builder.toString();
        }
        return value.toString();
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
        openMovement(type, null);
    }

    private void openMovement(String type, @Nullable Integer initialQuantity) {
        if (component == null) {
            toast(getString(R.string.error_generic));
            return;
        }
        StockMovementDialog.newInstance(component, type, initialQuantity)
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

    // ------------------------------------------------------------------ 删除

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
