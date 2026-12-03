package org.fbl.ecims.ui;

import android.app.Dialog;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.DialogFragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.fbl.ecims.R;
import org.fbl.ecims.api.ApiClient;
import org.fbl.ecims.api.ApiException;
import org.fbl.ecims.databinding.DialogRequisitionComponentBinding;
import org.fbl.ecims.model.Component;
import org.fbl.ecims.model.ComponentQuery;
import org.fbl.ecims.model.Page;
import org.fbl.ecims.util.Tasks;

import java.util.ArrayList;
import java.util.List;

/**
 * 申请单的元件选择器：搜索框（防抖）+ 分页列表，点击即回填并关闭。
 * 网络与 401 处理交给宿主 Activity（{@link Host}），保证生命周期一致。
 */
public class RequisitionComponentPicker extends DialogFragment {

    public static final String TAG = "RequisitionComponentPicker";

    private static final long SEARCH_DEBOUNCE_MS = 350L;
    private static final int PAGE_SIZE = 20;

    public interface Host {
        ApiClient pickerApi();

        void onComponentPicked(Component component);

        /** 401 等错误交给 Activity 统一处理（清 token、跳登录）。 */
        void onPickerError(ApiException error);
    }

    private DialogRequisitionComponentBinding binding;
    private ComponentAdapter adapter;

    private final Handler handler = new Handler(Looper.getMainLooper());

    private String keyword = "";
    private int page;
    private int pages = 1;
    private boolean loading;
    private boolean pendingReload;

    private final Runnable searchRunnable = new Runnable() {
        @Override
        public void run() {
            if (binding == null) {
                return;
            }
            String value = textOf(binding.etSearch);
            if (value.equals(keyword)) {
                return;
            }
            keyword = value;
            reload();
        }
    };

    public static RequisitionComponentPicker newInstance() {
        return new RequisitionComponentPicker();
    }

    @NonNull
    @Override
    public Dialog onCreateDialog(@Nullable Bundle savedInstanceState) {
        Context context = requireContext();
        binding = DialogRequisitionComponentBinding.inflate(LayoutInflater.from(context));

        adapter = new ComponentAdapter(this::pick);
        binding.recyclerView.setLayoutManager(new LinearLayoutManager(context));
        binding.recyclerView.setAdapter(adapter);
        binding.recyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                if (dy <= 0 || loading || binding == null) {
                    return;
                }
                if (!recyclerView.canScrollVertically(1) && page < pages) {
                    loadPage(page + 1, false);
                }
            }
        });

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
                return true;
            }
            return false;
        });
        binding.btnRetry.setOnClickListener(view -> loadPage(1, true));
        binding.btnMore.setOnClickListener(view -> {
            if (!loading && page < pages) {
                loadPage(page + 1, false);
            }
        });

        AlertDialog dialog = new MaterialAlertDialogBuilder(context)
                .setTitle(R.string.req_component_pick_title)
                .setView(binding.getRoot())
                .setNegativeButton(R.string.action_cancel, null)
                .create();
        loadPage(1, true);
        return dialog;
    }

    @Override
    public void onDestroyView() {
        handler.removeCallbacks(searchRunnable);
        binding = null;
        adapter = null;
        super.onDestroyView();
    }

    // ------------------------------------------------------------------ 加载

    private void reload() {
        handler.removeCallbacks(searchRunnable);
        if (loading) {
            pendingReload = true;
            return;
        }
        loadPage(1, true);
    }

    private void loadPage(final int targetPage, final boolean replace) {
        if (loading || binding == null) {
            return;
        }
        final Host host = host();
        if (host == null) {
            return;
        }
        loading = true;
        if (targetPage == 1) {
            binding.progressBar.setVisibility(View.VISIBLE);
            binding.stateView.setVisibility(View.GONE);
        }
        binding.btnMore.setEnabled(false);

        final ComponentQuery query = new ComponentQuery();
        query.keyword = keyword;
        query.page = targetPage;
        query.pageSize = PAGE_SIZE;

        Tasks.run(() -> host.pickerApi().components(query),
                new Tasks.Callback<Page<Component>>() {
                    @Override
                    public void onSuccess(Page<Component> result) {
                        if (!isAdded() || binding == null) {
                            loading = false;
                            return;
                        }
                        loading = false;
                        binding.progressBar.setVisibility(View.GONE);
                        if (pendingReload) {
                            pendingReload = false;
                            loadPage(1, true);
                            return;
                        }
                        if (result == null) {
                            showState(getString(R.string.req_picker_error), true);
                            return;
                        }
                        page = result.page;
                        pages = Math.max(result.pages, 1);
                        List<Component> list = result.results == null
                                ? new ArrayList<>() : result.results;
                        if (replace) {
                            adapter.submit(list);
                            binding.recyclerView.scrollToPosition(0);
                        } else {
                            List<Component> merged = new ArrayList<>(adapter.items());
                            merged.addAll(list);
                            adapter.submit(merged);
                        }
                        updateState();
                        updateMoreButton();
                    }

                    @Override
                    public void onError(ApiException error) {
                        if (!isAdded() || binding == null) {
                            loading = false;
                            return;
                        }
                        loading = false;
                        binding.progressBar.setVisibility(View.GONE);
                        if (pendingReload) {
                            pendingReload = false;
                            loadPage(1, true);
                            return;
                        }
                        if (error != null && error.isUnauthorized()) {
                            host.onPickerError(error);
                            dismissAllowingStateLoss();
                            return;
                        }
                        String message = error == null
                                ? getString(R.string.req_picker_error)
                                : error.userMessage();
                        if (adapter.itemCount() > 0) {
                            // 已有结果时不要把列表整个遮住，用 Toast 提示即可
                            binding.btnMore.setEnabled(true);
                            Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show();
                        } else {
                            showState(message, true);
                        }
                    }
                });
    }

    private void updateState() {
        if (binding == null) {
            return;
        }
        if (adapter.itemCount() > 0) {
            binding.stateView.setVisibility(View.GONE);
            return;
        }
        binding.stateView.setVisibility(View.VISIBLE);
        binding.tvState.setText(R.string.req_picker_empty);
        binding.btnRetry.setVisibility(View.GONE);
    }

    private void updateMoreButton() {
        if (binding == null) {
            return;
        }
        boolean hasMore = page < pages && adapter.itemCount() > 0;
        binding.btnMore.setVisibility(hasMore ? View.VISIBLE : View.GONE);
        binding.btnMore.setEnabled(!loading);
    }

    private void showState(String message, boolean retryable) {
        if (binding == null) {
            return;
        }
        binding.stateView.setVisibility(View.VISIBLE);
        binding.tvState.setText(message);
        binding.btnRetry.setVisibility(retryable ? View.VISIBLE : View.GONE);
        binding.btnMore.setVisibility(View.GONE);
    }

    // ------------------------------------------------------------------ 选择

    private void pick(Component component) {
        Host host = host();
        if (host != null) {
            host.onComponentPicked(component);
        }
        dismissAllowingStateLoss();
    }

    @Nullable
    private Host host() {
        return getActivity() instanceof Host ? (Host) getActivity() : null;
    }

    private static String textOf(android.widget.EditText editText) {
        return editText.getText() == null ? "" : editText.getText().toString().trim();
    }
}
