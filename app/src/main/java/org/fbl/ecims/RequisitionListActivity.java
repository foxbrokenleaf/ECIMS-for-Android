package org.fbl.ecims;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.fbl.ecims.api.ApiException;
import org.fbl.ecims.databinding.ActivityRequisitionListBinding;
import org.fbl.ecims.model.Requisition;
import org.fbl.ecims.model.RequisitionPage;
import org.fbl.ecims.ui.RequisitionAdapter;
import org.fbl.ecims.util.Tasks;

import java.util.ArrayList;
import java.util.List;

/**
 * 申请单列表：申请类型（入库/使用/报损）与状态筛选、下拉刷新、
 * 滚动到底自动加载下一页 + 页脚「加载更多」、空态与错误重试。
 */
public class RequisitionListActivity extends BaseActivity {

    private static final String EXTRA_KIND = "extra_kind";
    private static final String STATE_KIND = "state_kind";
    private static final String STATE_STATUS = "state_status";
    private static final int PAGE_SIZE = 20;

    private ActivityRequisitionListBinding binding;
    private RequisitionAdapter adapter;

    private String kind = Requisition.KIND_INBOUND;
    private String statusFilter;

    private int page;
    private int pages = 1;
    private boolean loading;
    private boolean pendingReload;

    private final ActivityResultLauncher<Intent> createLauncher = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == RESULT_OK && binding != null) {
                    reload();
                }
            });

    private final ActivityResultLauncher<Intent> detailLauncher = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == RESULT_OK && binding != null) {
                    reload();
                }
            });

    public static Intent intent(Context context, String kind) {
        Intent intent = new Intent(context, RequisitionListActivity.class);
        intent.putExtra(EXTRA_KIND, normalizeKind(kind));
        return intent;
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!session.isLoggedIn()) {
            goToLogin();
            return;
        }
        kind = resolveKind(savedInstanceState);
        statusFilter = savedInstanceState == null
                ? null : savedInstanceState.getString(STATE_STATUS);

        binding = ActivityRequisitionListBinding.inflate(getLayoutInflater());
        enableEdgeToEdge();
        setContentView(binding.getRoot());
        applyInsets(binding.getRoot(), false);

        binding.toolbar.setNavigationOnClickListener(view -> finish());
        updateTitle();
        setupList();
        setupActions();

        binding.chipGroupKind.check(kindChipId(kind));
        binding.chipGroupStatus.check(statusChipId(statusFilter));
        setupFilters();

        loadPage(1, true);
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString(STATE_KIND, kind);
        if (statusFilter == null) {
            outState.remove(STATE_STATUS);
        } else {
            outState.putString(STATE_STATUS, statusFilter);
        }
    }

    // ------------------------------------------------------------------ 初始化

    private String resolveKind(@Nullable Bundle state) {
        String value = state == null ? null : state.getString(STATE_KIND);
        if (value == null) {
            value = getIntent().getStringExtra(EXTRA_KIND);
        }
        return normalizeKind(value);
    }

    private void setupList() {
        adapter = new RequisitionAdapter(requisition ->
                detailLauncher.launch(RequisitionDetailActivity.intent(this, kind, requisition.id)));
        adapter.setOnLoadMoreListener(() -> {
            if (!loading && page < pages) {
                loadPage(page + 1, false);
            }
        });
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
    }

    private void setupActions() {
        binding.swipeRefresh.setOnRefreshListener(() -> loadPage(1, true));
        binding.btnRetry.setOnClickListener(view -> loadPage(1, true));
        binding.fabCreate.setOnClickListener(view ->
                createLauncher.launch(RequisitionCreateActivity.intent(this, kind)));
    }

    private void setupFilters() {
        binding.chipKindInbound.setOnCheckedChangeListener((view, checked) -> {
            if (checked) {
                switchKind(Requisition.KIND_INBOUND);
            }
        });
        binding.chipKindOutbound.setOnCheckedChangeListener((view, checked) -> {
            if (checked) {
                switchKind(Requisition.KIND_OUTBOUND);
            }
        });
        binding.chipKindDamage.setOnCheckedChangeListener((view, checked) -> {
            if (checked) {
                switchKind(Requisition.KIND_DAMAGE);
            }
        });

        binding.chipStatusAll.setOnCheckedChangeListener((view, checked) -> {
            if (checked) {
                switchStatus(null);
            }
        });
        binding.chipStatusPending.setOnCheckedChangeListener((view, checked) -> {
            if (checked) {
                switchStatus(Requisition.STATUS_PENDING);
            }
        });
        binding.chipStatusApproved.setOnCheckedChangeListener((view, checked) -> {
            if (checked) {
                switchStatus(Requisition.STATUS_APPROVED);
            }
        });
        binding.chipStatusRejected.setOnCheckedChangeListener((view, checked) -> {
            if (checked) {
                switchStatus(Requisition.STATUS_REJECTED);
            }
        });
        binding.chipStatusCanceled.setOnCheckedChangeListener((view, checked) -> {
            if (checked) {
                switchStatus(Requisition.STATUS_CANCELED);
            }
        });
    }

    private void switchKind(String value) {
        if (TextUtils.equals(kind, value)) {
            return;
        }
        kind = value;
        updateTitle();
        reload();
    }

    private void switchStatus(@Nullable String value) {
        if (TextUtils.equals(statusFilter, value)) {
            return;
        }
        statusFilter = value;
        reload();
    }

    private void updateTitle() {
        binding.toolbar.setTitle(getString(R.string.req_list_title_format,
                getString(kindLabelRes(kind))));
    }

    // ------------------------------------------------------------------ 数据加载

    private void reload() {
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
            adapter.setFooterVisible(false);
        }
        adapter.setLoadingMore(!replace);

        final String kindNow = kind;
        final String statusNow = statusFilter;
        Tasks.run(() -> api().requisitions(kindNow, statusNow, targetPage, PAGE_SIZE),
                new Tasks.Callback<RequisitionPage>() {
                    @Override
                    public void onSuccess(RequisitionPage result) {
                        if (!isAlive()) {
                            loading = false;
                            return;
                        }
                        finishLoad();
                        if (pendingReload) {
                            pendingReload = false;
                            loadPage(1, true);
                            return;
                        }
                        if (result == null) {
                            updateEmptyState(ApiException.network(getString(R.string.error_generic)));
                            return;
                        }
                        page = result.page;
                        pages = Math.max(result.pages, 1);
                        List<Requisition> list = result.results == null
                                ? new ArrayList<>() : result.results;
                        if (replace) {
                            adapter.submit(list);
                            binding.recyclerView.scrollToPosition(0);
                        } else {
                            List<Requisition> merged = new ArrayList<>(adapter.items());
                            merged.addAll(list);
                            adapter.submit(merged);
                        }
                        updateEmptyState(null);
                        adapter.setFooterVisible(page < pages && adapter.itemCount() > 0);
                    }

                    @Override
                    public void onError(ApiException error) {
                        if (!isAlive()) {
                            loading = false;
                            return;
                        }
                        finishLoad();
                        if (handleAuthFailure(error)) {
                            return;
                        }
                        if (pendingReload) {
                            pendingReload = false;
                            loadPage(1, true);
                            return;
                        }
                        updateEmptyState(error);
                        showError(error, () -> loadPage(targetPage, replace));
                    }
                });
    }

    private void finishLoad() {
        loading = false;
        if (binding == null) {
            return;
        }
        binding.swipeRefresh.setRefreshing(false);
        adapter.setLoadingMore(false);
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
            binding.tvEmptyTitle.setText(R.string.req_empty_title);
            binding.tvEmptyHint.setText(R.string.req_empty_hint);
            binding.btnRetry.setVisibility(View.GONE);
        }
    }

    // ------------------------------------------------------------------ 工具

    private static int kindChipId(String kind) {
        if (Requisition.KIND_OUTBOUND.equals(kind)) {
            return R.id.chipKindOutbound;
        }
        if (Requisition.KIND_DAMAGE.equals(kind)) {
            return R.id.chipKindDamage;
        }
        return R.id.chipKindInbound;
    }

    private static int statusChipId(@Nullable String status) {
        if (Requisition.STATUS_PENDING.equals(status)) {
            return R.id.chipStatusPending;
        }
        if (Requisition.STATUS_APPROVED.equals(status)) {
            return R.id.chipStatusApproved;
        }
        if (Requisition.STATUS_REJECTED.equals(status)) {
            return R.id.chipStatusRejected;
        }
        if (Requisition.STATUS_CANCELED.equals(status)) {
            return R.id.chipStatusCanceled;
        }
        return R.id.chipStatusAll;
    }

    private static int kindLabelRes(String kind) {
        if (Requisition.KIND_OUTBOUND.equals(kind)) {
            return R.string.req_kind_outbound;
        }
        if (Requisition.KIND_DAMAGE.equals(kind)) {
            return R.string.req_kind_damage;
        }
        return R.string.req_kind_inbound;
    }

    private static String normalizeKind(String kind) {
        if (Requisition.KIND_OUTBOUND.equals(kind)) {
            return Requisition.KIND_OUTBOUND;
        }
        if (Requisition.KIND_DAMAGE.equals(kind)) {
            return Requisition.KIND_DAMAGE;
        }
        return Requisition.KIND_INBOUND;
    }
}
