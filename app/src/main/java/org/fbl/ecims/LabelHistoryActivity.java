package org.fbl.ecims;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.fbl.ecims.api.ApiException;
import org.fbl.ecims.databinding.ActivityLabelHistoryBinding;
import org.fbl.ecims.model.Page;
import org.fbl.ecims.model.PrintRecord;
import org.fbl.ecims.ui.PrintRecordAdapter;
import org.fbl.ecims.util.Exports;
import org.fbl.ecims.util.Format;
import org.fbl.ecims.util.Tasks;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 标签打印记录：分页、搜索、按状态筛选、导出 xlsx。 */
public class LabelHistoryActivity extends BaseActivity {

    private static final long SEARCH_DEBOUNCE_MS = 350L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<PrintRecord> records = new ArrayList<>();

    private ActivityLabelHistoryBinding binding;
    private PrintRecordAdapter adapter;
    private String keyword = "";
    private String statusFilter = "";
    private int page;
    private int pages = 1;
    private boolean loading;
    private boolean pendingReload;
    private boolean exporting;

    private final Runnable searchRunnable = new Runnable() {
        @Override
        public void run() {
            String value = textOf(binding.etSearch);
            if (value.equals(keyword)) {
                return;
            }
            keyword = value;
            reload();
        }
    };

    public static Intent intent(Context context) {
        return new Intent(context, LabelHistoryActivity.class);
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!session.isLoggedIn()) {
            goToLogin();
            return;
        }
        binding = ActivityLabelHistoryBinding.inflate(getLayoutInflater());
        enableEdgeToEdge();
        setContentView(binding.getRoot());
        applyInsets(binding.getRoot(), false);

        binding.toolbar.setNavigationOnClickListener(view -> finish());
        binding.toolbar.inflateMenu(R.menu.menu_label_history);
        binding.toolbar.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == R.id.action_export_history) {
                export("/labels/history/export/");
                return true;
            }
            if (id == R.id.action_export_components) {
                export("/labels/export/components/");
                return true;
            }
            return false;
        });

        adapter = new PrintRecordAdapter(this::showRecordDetail);
        binding.recyclerView.setLayoutManager(new LinearLayoutManager(this));
        binding.recyclerView.setAdapter(adapter);
        binding.recyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                if (dy <= 0 || loading) {
                    return;
                }
                if (!recyclerView.canScrollVertically(1) && page < pages) {
                    loadPage(page + 1, false);
                }
            }
        });

        binding.swipeRefresh.setOnRefreshListener(() -> loadPage(1, true));
        binding.btnRetry.setOnClickListener(view -> loadPage(1, true));

        binding.etSearch.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                handler.removeCallbacks(searchRunnable);
                handler.postDelayed(searchRunnable, SEARCH_DEBOUNCE_MS);
            }
        });
        binding.etSearch.setOnEditorActionListener((view, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                handler.removeCallbacks(searchRunnable);
                keyword = textOf(binding.etSearch);
                reload();
                hideKeyboard();
                return true;
            }
            return false;
        });

        binding.chipAll.setOnCheckedChangeListener((view, checked) -> {
            if (checked) {
                statusFilter = "";
                reload();
            }
        });
        binding.chipSuccess.setOnCheckedChangeListener((view, checked) -> {
            if (checked) {
                statusFilter = "success";
                reload();
            }
        });
        binding.chipFailed.setOnCheckedChangeListener((view, checked) -> {
            if (checked) {
                statusFilter = "failed";
                reload();
            }
        });

        loadPage(1, true);
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(searchRunnable);
        super.onDestroy();
    }

    private void reload() {
        handler.removeCallbacks(searchRunnable);
        if (loading) {
            pendingReload = true;
            return;
        }
        loadPage(1, true);
    }

    private void loadPage(final int targetPage, final boolean replace) {
        if (loading) {
            return;
        }
        loading = true;
        if (replace) {
            binding.swipeRefresh.setRefreshing(true);
        }

        Tasks.run(() -> api().printHistory(keyword, statusFilter, targetPage, 20),
                new Tasks.Callback<Page<PrintRecord>>() {
                    @Override
                    public void onSuccess(Page<PrintRecord> result) {
                        loading = false;
                        if (!isAlive()) {
                            return;
                        }
                        binding.swipeRefresh.setRefreshing(false);
                        page = result.page;
                        pages = Math.max(result.pages, 1);
                        if (replace) {
                            records.clear();
                        }
                        if (result.results != null) {
                            records.addAll(result.results);
                        }
                        adapter.submit(records);
                        binding.recyclerView.scrollToPosition(0);
                        updateEmptyState(null);
                        afterLoadFinished();
                    }

                    @Override
                    public void onError(ApiException error) {
                        loading = false;
                        if (!isAlive()) {
                            return;
                        }
                        binding.swipeRefresh.setRefreshing(false);
                        if (handleAuthFailure(error)) {
                            return;
                        }
                        updateEmptyState(error);
                        showError(error, () -> loadPage(targetPage, replace));
                        afterLoadFinished();
                    }
                });
    }

    private void afterLoadFinished() {
        if (pendingReload) {
            pendingReload = false;
            loadPage(1, true);
        }
    }

    private void updateEmptyState(@Nullable ApiException error) {
        boolean empty = adapter.itemCount() == 0;
        binding.emptyView.setVisibility(empty ? View.VISIBLE : View.GONE);
        if (!empty) {
            return;
        }
        if (error != null) {
            binding.tvEmptyTitle.setText(R.string.empty_error_title);
            binding.tvEmptyHint.setText(error.userMessage());
            binding.btnRetry.setVisibility(View.VISIBLE);
        } else {
            binding.tvEmptyTitle.setText(R.string.label_history_empty);
            binding.tvEmptyHint.setText(R.string.empty_hint);
            binding.btnRetry.setVisibility(View.GONE);
        }
    }

    private void export(String path) {
        if (exporting) {
            return;
        }
        exporting = true;
        setExportEnabled(false);
        showMessage(getString(R.string.label_exporting), null, null);

        Map<String, String> params = new LinkedHashMap<>();
        if (keyword != null && !keyword.trim().isEmpty()) {
            params.put("q", keyword.trim());
        }
        if (!statusFilter.isEmpty()) {
            params.put("status", statusFilter);
        }
        Exports.download(this, api(), path, params, new Exports.Callback() {
            @Override
            public void onSaved(File file) {
                if (!isAlive()) {
                    return;
                }
                exporting = false;
                setExportEnabled(true);
                if (!Exports.open(LabelHistoryActivity.this, file)) {
                    toast(getString(R.string.label_export_open_failed, file.getAbsolutePath()));
                }
            }

            @Override
            public void onError(ApiException error) {
                if (!isAlive()) {
                    return;
                }
                exporting = false;
                setExportEnabled(true);
                if (handleAuthFailure(error)) {
                    return;
                }
                showError(error, null);
            }
        });
    }

    private void setExportEnabled(boolean enabled) {
        binding.toolbar.getMenu().findItem(R.id.action_export_history).setEnabled(enabled);
        binding.toolbar.getMenu().findItem(R.id.action_export_components).setEnabled(enabled);
    }

    private void showRecordDetail(PrintRecord record) {
        if (record == null) {
            return;
        }
        StringBuilder detail = new StringBuilder();
        appendLine(detail, getString(R.string.label_field_component), record.componentName);
        appendLine(detail, getString(R.string.label_field_model), record.componentModel);
        appendLine(detail, getString(R.string.label_field_template), record.templateName);
        appendLine(detail, getString(R.string.label_field_copies), String.valueOf(record.copies));
        appendLine(detail, getString(R.string.label_field_printer), record.printerName);
        appendLine(detail, getString(R.string.label_field_status), record.statusLabel());
        appendLine(detail, getString(R.string.label_field_operator), record.operator);
        appendLine(detail, getString(R.string.label_field_time), Format.dateTime(record.createdAt));
        appendLine(detail, getString(R.string.label_field_batch), record.batchId);
        appendLine(detail, getString(R.string.label_field_message), record.message);

        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.label_record_detail_title)
                .setMessage(detail.toString().trim())
                .setPositiveButton(R.string.action_ok, null)
                .show();
    }

    private static void appendLine(StringBuilder builder, String label, String value) {
        if (value == null || value.trim().isEmpty()) {
            return;
        }
        builder.append(label).append("：").append(value.trim()).append('\n');
    }

    private void hideKeyboard() {
        View focus = getCurrentFocus();
        if (focus == null) {
            return;
        }
        InputMethodManager manager =
                (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (manager != null) {
            manager.hideSoftInputFromWindow(focus.getWindowToken(), 0);
        }
    }

    private static String textOf(EditText editText) {
        return editText.getText() == null ? "" : editText.getText().toString().trim();
    }
}
