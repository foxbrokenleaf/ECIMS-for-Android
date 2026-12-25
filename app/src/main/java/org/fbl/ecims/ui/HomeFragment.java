package org.fbl.ecims.ui;

import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.PopupMenu;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.DividerItemDecoration;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.gson.Gson;
import com.google.gson.JsonSyntaxException;
import com.google.gson.reflect.TypeToken;

import org.fbl.ecims.ComponentDetailActivity;
import org.fbl.ecims.ComponentEditActivity;
import org.fbl.ecims.MainActivity;
import org.fbl.ecims.R;
import org.fbl.ecims.ScanActivity;
import org.fbl.ecims.api.ApiClient;
import org.fbl.ecims.api.ApiException;
import org.fbl.ecims.data.LocalCache;
import org.fbl.ecims.databinding.DialogHomeFilterBinding;
import org.fbl.ecims.databinding.FragmentHomeBinding;
import org.fbl.ecims.model.BulkDeleteResult;
import org.fbl.ecims.model.Category;
import org.fbl.ecims.model.Component;
import org.fbl.ecims.model.ComponentImportResult;
import org.fbl.ecims.model.ComponentQuery;
import org.fbl.ecims.model.Page;
import org.fbl.ecims.model.User;
import org.fbl.ecims.util.Exports;
import org.fbl.ecims.util.ScanPayload;
import org.fbl.ecims.util.Tasks;
import org.fbl.ecims.util.ThemeColors;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * 元件表（首页）：搜索、筛选胶囊（全部/低库存/缺货/品类）、排序、
 * 3/6 列表格、分页、扫码入口、助手入口、批量导入与批量删除。
 */
public class HomeFragment extends BaseFragment {

    public static final String SORT_DEFAULT = "default";
    public static final String SORT_NAME = "name";
    public static final String SORT_STOCK_ASC = "stock_asc";
    public static final String SORT_STOCK_DESC = "stock_desc";

    private static final int MODE_ALL = 0;
    private static final int MODE_LOW = 1;
    private static final int MODE_OUT = 2;
    private static final int MODE_CATEGORY = 3;

    private static final int PAGE_SIZE = 20;
    private static final int MAX_ALL_PAGES = 50;
    private static final long SEARCH_DEBOUNCE_MS = 350L;
    private static final long MAX_IMPORT_BYTES = 10L * 1024 * 1024;

    private static final String STATE_KEYWORD = "keyword";
    private static final String STATE_MODE = "mode";
    private static final String STATE_CATEGORY_ID = "category_id";
    private static final String STATE_CATEGORY_NAME = "category_name";
    private static final String STATE_MOUNT = "mount_type";
    private static final String STATE_SORT = "sort_mode";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Gson gson = new Gson();
    private final List<Category> categories = new ArrayList<>();
    private final List<TextView> categoryChips = new ArrayList<>();
    private final List<Long> categoryChipIds = new ArrayList<>();

    private FragmentHomeBinding binding;
    private ComponentAdapter adapter;

    private String keyword = "";
    private int filterMode = MODE_ALL;
    private Long categoryId;
    private String categoryName;
    private String mountType;
    private String sortMode = SORT_DEFAULT;

    private int page;
    private int pages = 1;
    private boolean loading;
    private boolean pendingReload;
    private boolean categoriesLoaded;
    private boolean categoriesLoading;
    private boolean superuser;

    private boolean summaryLoading;
    private boolean summaryPending;
    private boolean summaryLoaded;
    private int totalCount;
    private int lowCount;
    private int outCount;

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

    private final ActivityResultLauncher<Intent> scanLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (binding == null || result.getResultCode() != android.app.Activity.RESULT_OK) {
                    return;
                }
                String componentJson = result.getData() == null ? null : result.getData()
                        .getStringExtra(ScanActivity.EXTRA_COMPONENT_JSON);
                if (componentJson != null) {
                    try {
                        Component scanned = gson.fromJson(componentJson, Component.class);
                        if (scanned != null) {
                            openScannedComponent(scanned);
                            return;
                        }
                    } catch (JsonSyntaxException ignored) {
                        // 扫码结果回传失败时退回普通刷新
                    }
                }
                boolean changed = result.getData() != null && result.getData()
                        .getBooleanExtra(ScanActivity.EXTRA_CHANGED, false);
                refreshSummary();
                reload();
                if (changed) {
                    showMessage(getString(R.string.home_scan_updated), null, null);
                }
            });

    private final ActivityResultLauncher<Intent> detailLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (binding == null || result.getResultCode() != android.app.Activity.RESULT_OK
                        || result.getData() == null) {
                    return;
                }
                String json = result.getData().getStringExtra(ComponentDetailActivity.RESULT_COMPONENT);
                if (json != null) {
                    try {
                        Component updated = gson.fromJson(json, Component.class);
                        if (updated != null) {
                            boolean deleted = result.getData().getBooleanExtra(
                                    ComponentDetailActivity.RESULT_DELETED, false);
                            if (deleted || !updated.active) {
                                adapter.remove(updated.id);
                            } else {
                                adapter.replace(updated);
                            }
                            updateEmptyState(null);
                        }
                    } catch (JsonSyntaxException ignored) {
                        // 回写失败不影响列表展示
                    }
                }
                refreshSummary();
                if (filterMode == MODE_LOW || filterMode == MODE_OUT) {
                    reload();
                }
            });

    private final ActivityResultLauncher<String[]> importFileLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri != null && binding != null) {
                    startImport(uri);
                }
            });

    private final ActivityResultLauncher<Intent> componentEditorLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (binding != null && result.getResultCode() == android.app.Activity.RESULT_OK) {
                    refreshSummary();
                    reload();
                }
            });

    private void openScannedComponent(Component scanned) {
        detailLauncher.launch(ComponentDetailActivity.intent(requireContext(), scanned));
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) {
            restoreState(savedInstanceState);
        }
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = FragmentHomeBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        User user = session.user();
        superuser = user != null && user.superuser;

        adapter = new ComponentAdapter(this::openDetail, component -> enterSelection(component.id));
        adapter.setOnSelectionChanged(this::updateSelectionUi);
        binding.recyclerView.setLayoutManager(new LinearLayoutManager(requireContext()));
        binding.recyclerView.setAdapter(adapter);
        DividerItemDecoration divider = new DividerItemDecoration(
                requireContext(), DividerItemDecoration.VERTICAL);
        divider.setDrawable(ContextCompat.getDrawable(requireContext(), R.drawable.divider_line2));
        binding.recyclerView.addItemDecoration(divider);
        binding.recyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                if (dy <= 0 || loading || needsFullLoad()) {
                    return;
                }
                if (!recyclerView.canScrollVertically(1) && page < pages) {
                    loadPage(page + 1, false);
                }
            }
        });

        binding.swipeRefresh.setOnRefreshListener(() -> {
            refreshSummary();
            ensureCategories();
            reload();
        });
        binding.btnScan.setOnClickListener(v ->
                scanLauncher.launch(ScanActivity.openIntent(requireContext())));
        binding.btnAssistant.setOnClickListener(v -> openAssistant());
        binding.btnSort.setOnClickListener(v -> showSortDialog());
        binding.btnAdd.setVisibility(superuser ? View.VISIBLE : View.GONE);
        binding.btnAdd.setOnClickListener(v -> showAddMenu());
        binding.btnRetry.setOnClickListener(v -> {
            refreshSummary();
            reload();
        });
        binding.btnCancelSelection.setOnClickListener(v -> exitSelection());
        binding.btnDeleteSelected.setOnClickListener(v -> confirmBulkDelete());
        binding.btnDeleteSelected.setTextColor(ThemeColors.accent(requireContext()));
        binding.chipAll.setOnClickListener(v -> selectMode(MODE_ALL, null));
        binding.chipLow.setOnClickListener(v -> selectMode(MODE_LOW, null));
        binding.chipOut.setOnClickListener(v -> selectMode(MODE_OUT, null));

        setupSearch();
        applyHeaderVisibility();
        applyFilterVisual();
        binding.etSearch.setText(keyword);
        binding.etSearch.setSelection(binding.etSearch.getText() == null
                ? 0 : binding.etSearch.getText().length());
        binding.btnClearSearch.setVisibility(keyword.isEmpty() ? View.GONE : View.VISIBLE);

        ensureCategories();
        refreshSummary();
        reload();
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString(STATE_KEYWORD, keyword);
        outState.putInt(STATE_MODE, filterMode);
        outState.putString(STATE_CATEGORY_NAME, categoryName);
        outState.putString(STATE_MOUNT, mountType);
        outState.putString(STATE_SORT, sortMode);
        if (categoryId != null) {
            outState.putLong(STATE_CATEGORY_ID, categoryId);
        }
    }

    @Override
    public void onDestroyView() {
        handler.removeCallbacks(searchRunnable);
        binding = null;
        adapter = null;
        categoryChips.clear();
        categoryChipIds.clear();
        super.onDestroyView();
    }

    @Override
    public void onShown() {
        if (binding == null) {
            return;
        }
        if (summaryLoaded) {
            refreshSummary();
        }
        ensureCategories();
    }

    // ------------------------------------------------------------------ 状态

    private void restoreState(Bundle state) {
        keyword = state.getString(STATE_KEYWORD, "");
        filterMode = state.getInt(STATE_MODE, MODE_ALL);
        if (state.containsKey(STATE_CATEGORY_ID)) {
            categoryId = state.getLong(STATE_CATEGORY_ID);
        }
        categoryName = state.getString(STATE_CATEGORY_NAME);
        mountType = state.getString(STATE_MOUNT);
        sortMode = normalizeSort(state.getString(STATE_SORT));
        if (filterMode == MODE_CATEGORY && categoryId == null) {
            filterMode = MODE_ALL;
        }
    }

    private static String normalizeSort(@Nullable String value) {
        if (SORT_NAME.equals(value) || SORT_STOCK_ASC.equals(value)
                || SORT_STOCK_DESC.equals(value)) {
            return value;
        }
        return SORT_DEFAULT;
    }

    // ------------------------------------------------------------------ 初始化

    private void setupSearch() {
        binding.etSearch.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (binding == null) {
                    return;
                }
                String text = s == null ? "" : s.toString();
                binding.btnClearSearch.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
                handler.removeCallbacks(searchRunnable);
                handler.postDelayed(searchRunnable, SEARCH_DEBOUNCE_MS);
            }
        });
        binding.etSearch.setOnEditorActionListener((view, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                handler.removeCallbacks(searchRunnable);
                keyword = textOf(binding.etSearch);
                hideKeyboard();
                reload();
                return true;
            }
            return false;
        });
        binding.btnClearSearch.setOnClickListener(v -> {
            binding.etSearch.setText("");
            keyword = "";
            handler.removeCallbacks(searchRunnable);
            reload();
        });
    }

    private void applyHeaderVisibility() {
        boolean wide = getResources().getBoolean(R.bool.wide_screen);
        binding.tvHeaderCode.setVisibility(wide ? View.VISIBLE : View.GONE);
        binding.tvHeaderStatus.setVisibility(wide ? View.VISIBLE : View.GONE);
        binding.tvHeaderTime.setVisibility(wide ? View.VISIBLE : View.GONE);
    }

    private void applyFilterVisual() {
        if (binding == null) {
            return;
        }
        binding.chipAll.setSelected(filterMode == MODE_ALL);
        binding.chipLow.setSelected(filterMode == MODE_LOW);
        binding.chipOut.setSelected(filterMode == MODE_OUT);
        for (int index = 0; index < categoryChips.size(); index++) {
            Long id = categoryChipIds.get(index);
            categoryChips.get(index).setSelected(filterMode == MODE_CATEGORY
                    && categoryId != null && id != null && id.equals(categoryId));
        }
        int desiredSort = SORT_DEFAULT.equals(sortMode) && mountType == null
                ? R.color.ecims_ink : R.attr.accentColor;
        int color = desiredSort == R.attr.accentColor
                ? ThemeColors.accent(requireContext())
                : ThemeColors.ink(requireContext());
        binding.btnSort.setImageTintList(ColorStateList.valueOf(color));
    }

    private void selectMode(int mode, @Nullable Long category) {
        if (filterMode == mode && (mode != MODE_CATEGORY
                || (categoryId != null && categoryId.equals(category)))) {
            if (mode == MODE_CATEGORY) {
                // 再点一次已选品类回到全部
                filterMode = MODE_ALL;
                categoryId = null;
                categoryName = null;
                applyFilterVisual();
                reload();
            }
            return;
        }
        filterMode = mode;
        categoryId = category;
        if (mode != MODE_CATEGORY) {
            categoryName = null;
        }
        applyFilterVisual();
        reload();
    }

    private void openAssistant() {
        if (getActivity() instanceof MainActivity) {
            ((MainActivity) getActivity()).openAssistant();
        }
    }

    // ------------------------------------------------------------------ 数据加载

    private boolean isDefaultQuery() {
        return (keyword == null || keyword.isEmpty())
                && filterMode == MODE_ALL
                && mountType == null
                && SORT_DEFAULT.equals(sortMode);
    }

    private boolean needsFullLoad() {
        return !SORT_DEFAULT.equals(sortMode) || filterMode == MODE_OUT;
    }

    private ComponentQuery buildQuery(int targetPage) {
        ComponentQuery query = new ComponentQuery();
        query.keyword = keyword;
        if (filterMode == MODE_CATEGORY) {
            query.categoryId = categoryId;
        }
        query.mountType = mountType;
        query.lowStock = filterMode == MODE_LOW || filterMode == MODE_OUT;
        query.hasStock = false;
        query.page = targetPage;
        query.pageSize = PAGE_SIZE;
        return query;
    }

    private void reload() {
        handler.removeCallbacks(searchRunnable);
        if (binding == null) {
            return;
        }
        if (loading) {
            pendingReload = true;
            return;
        }
        if (needsFullLoad()) {
            loadAll();
        } else {
            loadPage(1, true);
        }
    }

    private void loadPage(final int targetPage, final boolean replace) {
        if (loading || binding == null) {
            return;
        }
        loading = true;
        if (replace) {
            binding.swipeRefresh.setRefreshing(true);
        }
        adapter.setFooterVisible(false);

        final ComponentQuery query = buildQuery(targetPage);
        final ApiClient client = api();
        Tasks.run(() -> client.components(query), new Tasks.Callback<Page<Component>>() {
            @Override
            public void onSuccess(Page<Component> result) {
                if (binding == null) {
                    loading = false;
                    return;
                }
                finishLoad();
                if (!isAlive() || result == null) {
                    return;
                }
                page = result.page;
                pages = Math.max(result.pages, 1);
                List<Component> list = result.results == null
                        ? new ArrayList<>() : result.results;
                if (replace) {
                    adapter.submit(list);
                    binding.recyclerView.scrollToPosition(0);
                    if (isDefaultQuery()) {
                        LocalCache.putComponents(requireContext(), gson.toJson(list));
                    }
                } else {
                    List<Component> merged = new ArrayList<>(adapter.items());
                    merged.addAll(list);
                    adapter.submit(merged);
                }
                updateEmptyState(null);
                updateFooter();
                afterLoadFinished();
            }

            @Override
            public void onError(ApiException error) {
                if (binding == null) {
                    loading = false;
                    return;
                }
                finishLoad();
                if (!isAlive()) {
                    return;
                }
                if (handleAuthFailure(error)) {
                    return;
                }
                if (replace && adapter.itemCount() == 0 && isDefaultQuery()
                        && showCachedComponents()) {
                    updateEmptyState(null);
                    showMessage(getString(R.string.cached_hint), null, null);
                    afterLoadFinished();
                    return;
                }
                updateEmptyState(error);
                showError(error, () -> loadPage(targetPage, replace));
                afterLoadFinished();
            }
        });
    }

    /** 非默认排序 / 缺货筛选：抓取全部匹配项后本地处理。 */
    private void loadAll() {
        if (loading || binding == null) {
            return;
        }
        loading = true;
        binding.swipeRefresh.setRefreshing(true);
        adapter.setFooterVisible(false);

        final ApiClient client = api();
        final int mode = filterMode;
        final String sort = sortMode;
        final ComponentQuery query = buildQuery(1);
        query.pageSize = ApiClient.MAX_PAGE_SIZE;
        Tasks.run(() -> {
            List<Component> all = new ArrayList<>();
            boolean truncated = false;
            Page<Component> first = client.components(query);
            if (first != null) {
                if (first.results != null) {
                    all.addAll(first.results);
                }
                int totalPages = Math.max(first.pages, 1);
                if (totalPages > MAX_ALL_PAGES) {
                    totalPages = MAX_ALL_PAGES;
                    truncated = true;
                }
                for (int nextPage = 2; nextPage <= totalPages; nextPage++) {
                    query.page = nextPage;
                    Page<Component> next = client.components(query);
                    if (next != null && next.results != null) {
                        all.addAll(next.results);
                    }
                }
            }
            if (mode == MODE_OUT) {
                List<Component> zero = new ArrayList<>();
                for (Component component : all) {
                    if (component.stockQuantity <= 0) {
                        zero.add(component);
                    }
                }
                all = zero;
            }
            sortComponents(all, sort);
            return new AllResult(all, truncated);
        }, new Tasks.Callback<AllResult>() {
            @Override
            public void onSuccess(AllResult result) {
                if (binding == null) {
                    loading = false;
                    return;
                }
                loading = false;
                binding.swipeRefresh.setRefreshing(false);
                if (!isAlive() || result == null) {
                    return;
                }
                page = 1;
                pages = 1;
                adapter.submit(result.items);
                binding.recyclerView.scrollToPosition(0);
                updateEmptyState(null);
                if (result.truncated) {
                    toast(getString(R.string.home_sort_truncated));
                }
                afterLoadFinished();
            }

            @Override
            public void onError(ApiException error) {
                if (binding == null) {
                    loading = false;
                    return;
                }
                loading = false;
                binding.swipeRefresh.setRefreshing(false);
                if (!isAlive()) {
                    return;
                }
                if (handleAuthFailure(error)) {
                    return;
                }
                updateEmptyState(error);
                showError(error, HomeFragment.this::reload);
                afterLoadFinished();
            }
        });
    }

    private static void sortComponents(List<Component> list, String sort) {
        if (SORT_DEFAULT.equals(sort)) {
            return;
        }
        Comparator<Component> comparator;
        if (SORT_NAME.equals(sort)) {
            comparator = (left, right) -> nameOf(left).compareToIgnoreCase(nameOf(right));
        } else if (SORT_STOCK_ASC.equals(sort)) {
            comparator = (left, right) -> Integer.compare(left.stockQuantity, right.stockQuantity);
        } else {
            comparator = (left, right) -> Integer.compare(right.stockQuantity, left.stockQuantity);
        }
        Collections.sort(list, comparator);
    }

    private static String nameOf(Component component) {
        if (component == null) {
            return "";
        }
        if (component.name != null && !component.name.trim().isEmpty()) {
            return component.name.trim();
        }
        return component.modelNumber == null ? "" : component.modelNumber.trim();
    }

    private void finishLoad() {
        loading = false;
        if (binding != null) {
            binding.swipeRefresh.setRefreshing(false);
        }
    }

    private void afterLoadFinished() {
        if (pendingReload && binding != null && !loading) {
            pendingReload = false;
            reload();
        }
    }

    private void updateFooter() {
        boolean hasMore = page < pages && adapter.itemCount() > 0 && !needsFullLoad();
        adapter.setFooterVisible(hasMore);
    }

    private void updateEmptyState(@Nullable ApiException error) {
        if (binding == null) {
            return;
        }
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
            binding.tvEmptyTitle.setText(R.string.empty_title);
            binding.tvEmptyHint.setText(R.string.empty_hint);
            binding.btnRetry.setVisibility(View.GONE);
        }
    }

    private boolean showCachedComponents() {
        String cached = LocalCache.components(requireContext());
        if (cached == null) {
            return false;
        }
        Type type = new TypeToken<List<Component>>() {
        }.getType();
        List<Component> list;
        try {
            list = gson.fromJson(cached, type);
        } catch (JsonSyntaxException e) {
            return false;
        }
        if (list == null || list.isEmpty()) {
            return false;
        }
        adapter.submit(list);
        page = 1;
        pages = 1;
        return true;
    }

    // ------------------------------------------------------------------ 汇总数字（标题 / 胶囊）

    private void refreshSummary() {
        if (binding == null) {
            return;
        }
        if (summaryLoading) {
            summaryPending = true;
            return;
        }
        summaryLoading = true;
        final ApiClient client = api();
        Tasks.run(() -> {
            ComponentQuery all = new ComponentQuery();
            all.pageSize = 1;
            ComponentQuery low = new ComponentQuery();
            low.pageSize = 1;
            low.lowStock = true;
            ComponentQuery has = new ComponentQuery();
            has.pageSize = 1;
            has.hasStock = true;
            int total = client.components(all).count;
            int lowStock = client.components(low).count;
            int hasStock = client.components(has).count;
            return new Summary(total, lowStock, Math.max(0, total - hasStock));
        }, new Tasks.Callback<Summary>() {
            @Override
            public void onSuccess(Summary value) {
                if (binding == null) {
                    summaryLoading = false;
                    return;
                }
                summaryLoading = false;
                if (!isAlive() || value == null) {
                    return;
                }
                summaryLoaded = true;
                totalCount = value.total;
                lowCount = value.low;
                outCount = value.out;
                applySummaryText();
                if (summaryPending) {
                    summaryPending = false;
                    refreshSummary();
                }
            }

            @Override
            public void onError(ApiException error) {
                if (binding == null) {
                    summaryLoading = false;
                    return;
                }
                summaryLoading = false;
                if (!isAlive()) {
                    return;
                }
                if (handleAuthFailure(error)) {
                    return;
                }
                if (summaryPending) {
                    summaryPending = false;
                    refreshSummary();
                }
            }
        });
    }

    private void applySummaryText() {
        if (binding == null) {
            return;
        }
        if (!summaryLoaded) {
            binding.tvTitle.setText(R.string.title_components_plain);
            binding.chipAll.setText(R.string.home_total_label);
            binding.chipLow.setText(R.string.home_low_label);
            binding.chipOut.setText(R.string.home_out_label);
            return;
        }
        binding.tvTitle.setText(getString(R.string.title_components_format, totalCount));
        binding.chipAll.setText(getString(R.string.chip_all_format, totalCount));
        binding.chipLow.setText(getString(R.string.chip_low_format, lowCount));
        binding.chipOut.setText(getString(R.string.chip_out_format, outCount));
    }

    // ------------------------------------------------------------------ 品类胶囊

    private void ensureCategories() {
        if (categoriesLoaded && !categories.isEmpty()) {
            return;
        }
        if (categoriesLoading) {
            return;
        }
        if (categories.isEmpty()) {
            loadCachedCategories();
            if (!categories.isEmpty()) {
                categoriesLoaded = true;
                rebuildCategoryChips();
            }
        }
        categoriesLoading = true;
        final ApiClient client = api();
        Tasks.run(() -> client.categories(null), new Tasks.Callback<List<Category>>() {
            @Override
            public void onSuccess(List<Category> value) {
                categoriesLoading = false;
                if (!isAlive() || binding == null) {
                    return;
                }
                categories.clear();
                if (value != null) {
                    categories.addAll(Category.sorted(value));
                }
                categoriesLoaded = true;
                LocalCache.putCategories(requireContext(), gson.toJson(categories));
                rebuildCategoryChips();
            }

            @Override
            public void onError(ApiException error) {
                categoriesLoading = false;
                if (!isAlive()) {
                    return;
                }
                categoriesLoaded = !categories.isEmpty();
                handleAuthFailure(error);
            }
        });
    }

    /** 品类管理改动后由 MainActivity 调用。 */
    public void refreshCategories() {
        categoriesLoaded = false;
        if (binding != null) {
            ensureCategories();
        }
    }

    private void loadCachedCategories() {
        String cached = LocalCache.categories(requireContext());
        if (cached == null) {
            return;
        }
        Type type = new TypeToken<List<Category>>() {
        }.getType();
        try {
            List<Category> list = gson.fromJson(cached, type);
            if (list != null && !list.isEmpty()) {
                categories.addAll(list);
            }
        } catch (JsonSyntaxException ignored) {
            // 缓存损坏，忽略
        }
    }

    private void rebuildCategoryChips() {
        if (binding == null) {
            return;
        }
        int base = 3;
        int current = binding.chipRow.getChildCount();
        if (current > base) {
            binding.chipRow.removeViews(base, current - base);
        }
        categoryChips.clear();
        categoryChipIds.clear();

        List<Category> topLevel = new ArrayList<>();
        for (Category category : categories) {
            if (category.parentId == null) {
                topLevel.add(category);
            }
        }
        if (topLevel.isEmpty()) {
            topLevel.addAll(categories);
        }
        LayoutInflater inflater = LayoutInflater.from(requireContext());
        for (final Category category : topLevel) {
            TextView chip = (TextView) inflater.inflate(R.layout.item_chip,
                    binding.chipRow, false);
            chip.setText(category.fullPathOrName());
            chip.setOnClickListener(v -> selectMode(MODE_CATEGORY, category.id));
            binding.chipRow.addView(chip);
            categoryChips.add(chip);
            categoryChipIds.add(category.id);
        }
        applyFilterVisual();
    }

    /** 品类页点击某个品类后，切到元件标签并筛选该品类。 */
    public void setCategoryFilter(long id, @Nullable String name) {
        filterMode = MODE_CATEGORY;
        categoryId = id;
        categoryName = name;
        if (binding != null) {
            applyFilterVisual();
            reload();
        }
    }

    /** 账户页点击「库存提醒」后，切到元件标签并只看低库存。 */
    public void setLowStockFilter() {
        filterMode = MODE_LOW;
        categoryId = null;
        categoryName = null;
        if (binding != null) {
            applyFilterVisual();
            reload();
        }
    }

    /** 扫码页识别到非 UID 内容后，按关键字搜索。 */
    public void setSearchKeyword(@Nullable String value) {
        keyword = value == null ? "" : value.trim();
        if (binding != null) {
            handler.removeCallbacks(searchRunnable);
            binding.etSearch.setText(keyword);
            binding.etSearch.setSelection(binding.etSearch.getText() == null
                    ? 0 : binding.etSearch.getText().length());
            binding.btnClearSearch.setVisibility(keyword.isEmpty() ? View.GONE : View.VISIBLE);
            reload();
        }
    }

    // ------------------------------------------------------------------ 排序 / 筛选

    private void showSortDialog() {
        final DialogHomeFilterBinding dialogBinding =
                DialogHomeFilterBinding.inflate(getLayoutInflater());
        int sortButton = R.id.rbSortDefault;
        if (SORT_NAME.equals(sortMode)) {
            sortButton = R.id.rbSortName;
        } else if (SORT_STOCK_ASC.equals(sortMode)) {
            sortButton = R.id.rbSortStockAsc;
        } else if (SORT_STOCK_DESC.equals(sortMode)) {
            sortButton = R.id.rbSortStockDesc;
        }
        dialogBinding.rgSort.check(sortButton);
        int mountButton = R.id.rbMountAll;
        if ("SMD".equals(mountType)) {
            mountButton = R.id.rbMountSmd;
        } else if ("THT".equals(mountType)) {
            mountButton = R.id.rbMountTht;
        } else if ("OTHER".equals(mountType)) {
            mountButton = R.id.rbMountOther;
        }
        dialogBinding.rgMount.check(mountButton);

        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.home_sort_title)
                .setView(dialogBinding.getRoot())
                .setPositiveButton(R.string.action_ok, (dialog, which) -> {
                    String newSort = SORT_DEFAULT;
                    int checkedSort = dialogBinding.rgSort.getCheckedRadioButtonId();
                    if (checkedSort == R.id.rbSortName) {
                        newSort = SORT_NAME;
                    } else if (checkedSort == R.id.rbSortStockAsc) {
                        newSort = SORT_STOCK_ASC;
                    } else if (checkedSort == R.id.rbSortStockDesc) {
                        newSort = SORT_STOCK_DESC;
                    }
                    String newMount = null;
                    int checkedMount = dialogBinding.rgMount.getCheckedRadioButtonId();
                    if (checkedMount == R.id.rbMountSmd) {
                        newMount = "SMD";
                    } else if (checkedMount == R.id.rbMountTht) {
                        newMount = "THT";
                    } else if (checkedMount == R.id.rbMountOther) {
                        newMount = "OTHER";
                    }
                    boolean changed = !newSort.equals(sortMode);
                    boolean mountChanged = newMount == null ? mountType != null
                            : !newMount.equals(mountType);
                    if (!changed && !mountChanged) {
                        return;
                    }
                    sortMode = newSort;
                    mountType = newMount;
                    applyFilterVisual();
                    reload();
                })
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    // ------------------------------------------------------------------ 助手 / 新增菜单

    private void showAddMenu() {
        PopupMenu menu = new PopupMenu(requireContext(), binding.btnAdd);
        menu.getMenu().add(0, 1, 0, R.string.home_add_new);
        menu.getMenu().add(0, 2, 0, R.string.home_add_import);
        menu.getMenu().add(0, 3, 0, R.string.import_download_template);
        menu.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == 1) {
                componentEditorLauncher.launch(ComponentEditActivity.createIntent(requireContext()));
                return true;
            }
            if (item.getItemId() == 2) {
                showImportDialog();
                return true;
            }
            if (item.getItemId() == 3) {
                downloadImportTemplate();
                return true;
            }
            return false;
        });
        menu.show();
    }

    // ------------------------------------------------------------------ 多选 / 批量删除

    public boolean isSelecting() {
        return adapter != null && adapter.isSelectionMode();
    }

    /** 返回键：处于多选时退出多选并返回 true。 */
    public boolean consumeBack() {
        if (!isSelecting()) {
            return false;
        }
        exitSelection();
        return true;
    }

    public void clearSelectionIfNeeded() {
        if (isSelecting()) {
            exitSelection();
        }
    }

    private void enterSelection(long componentId) {
        if (adapter == null || binding == null) {
            return;
        }
        adapter.setSelectionMode(true);
        adapter.toggleSelection(componentId);
        updateSelectionUi();
    }

    private void exitSelection() {
        if (adapter == null) {
            return;
        }
        adapter.setSelectionMode(false);
        updateSelectionUi();
    }

    private void updateSelectionUi() {
        if (adapter == null || binding == null) {
            return;
        }
        boolean selecting = adapter.isSelectionMode();
        binding.selectionBar.setVisibility(selecting ? View.VISIBLE : View.GONE);
        binding.headerSelectionSpace.setVisibility(selecting ? View.VISIBLE : View.GONE);
        binding.btnAssistant.setVisibility(selecting ? View.GONE : View.VISIBLE);
        binding.btnSort.setVisibility(selecting ? View.GONE : View.VISIBLE);
        binding.btnAdd.setVisibility(selecting || !superuser ? View.GONE : View.VISIBLE);
        if (selecting) {
            binding.tvSelectionCount.setText(getString(R.string.selection_count_format,
                    adapter.selectedCount()));
        }
    }

    private void confirmBulkDelete() {
        if (adapter == null) {
            return;
        }
        final List<Long> ids = adapter.selectedIds();
        if (ids.isEmpty()) {
            toast(getString(R.string.selection_count_format, 0));
            return;
        }
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.bulk_delete_title)
                .setMessage(R.string.bulk_delete_message)
                .setPositiveButton(R.string.action_delete_selected, (dialog, which) -> bulkDelete(ids))
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    private void bulkDelete(final List<Long> ids) {
        final ApiClient client = api();
        Tasks.run(() -> client.bulkDeleteComponents(ids),
                new Tasks.Callback<BulkDeleteResult>() {
                    @Override
                    public void onSuccess(BulkDeleteResult result) {
                        if (!isAlive() || binding == null || result == null) {
                            return;
                        }
                        showBulkDeleteResult(result);
                        exitSelection();
                        refreshSummary();
                        reload();
                    }

                    @Override
                    public void onError(ApiException error) {
                        if (!isAlive()) {
                            return;
                        }
                        if (handleAuthFailure(error)) {
                            return;
                        }
                        showError(error, () -> bulkDelete(ids));
                    }
                });
    }

    private void showBulkDeleteResult(BulkDeleteResult result) {
        StringBuilder message = new StringBuilder(getString(
                R.string.bulk_delete_result_format, result.deleted,
                result.protectedOrEmpty().size()));
        if (!result.protectedOrEmpty().isEmpty()) {
            StringBuilder names = new StringBuilder();
            List<BulkDeleteResult.ProtectedComponent> protectedItems = result.protectedOrEmpty();
            for (int index = 0; index < protectedItems.size() && index < 10; index++) {
                if (names.length() > 0) {
                    names.append("、");
                }
                BulkDeleteResult.ProtectedComponent item = protectedItems.get(index);
                names.append(item.modelNumber == null ? String.valueOf(item.id) : item.modelNumber);
            }
            message.append('\n').append(getString(R.string.bulk_delete_protected_format, names));
        }
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.bulk_delete_result_title)
                .setMessage(message)
                .setPositiveButton(R.string.action_ok, null)
                .show();
    }

    // ------------------------------------------------------------------ 批量导入

    private void showImportDialog() {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.import_title)
                .setMessage(R.string.import_message)
                .setPositiveButton(R.string.import_pick_file, (dialog, which) ->
                        importFileLauncher.launch(new String[]{
                                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                                "text/csv", "text/comma-separated-values",
                                "application/vnd.ms-excel", "*/*"}))
                .setNeutralButton(R.string.import_download_template,
                        (dialog, which) -> downloadImportTemplate())
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    private void downloadImportTemplate() {
        showMessage(getString(R.string.import_template_downloading), null, null);
        final ApiClient client = api();
        Exports.download(requireContext(), client, "/components/import/template/", null,
                new Exports.Callback() {
                    @Override
                    public void onSaved(java.io.File file) {
                        if (!isAlive()) {
                            return;
                        }
                        if (!Exports.open(requireContext(), file)) {
                            toast(getString(R.string.label_export_open_failed,
                                    file.getAbsolutePath()));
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
                        showError(error, HomeFragment.this::downloadImportTemplate);
                    }
                });
    }

    private void startImport(final Uri uri) {
        long size = querySize(uri);
        if (size > MAX_IMPORT_BYTES) {
            toast(getString(R.string.import_file_too_large));
            return;
        }
        final String displayName = displayName(uri);
        final String mime = requireContext().getContentResolver().getType(uri);
        showMessage(getString(R.string.import_reading), null, null);
        Tasks.run(() -> new ApiClient.UploadFile(readBytes(uri), displayName, mime),
                new Tasks.Callback<ApiClient.UploadFile>() {
                    @Override
                    public void onSuccess(ApiClient.UploadFile value) {
                        if (!isAlive()) {
                            return;
                        }
                        uploadImport(value);
                    }

                    @Override
                    public void onError(ApiException error) {
                        if (!isAlive()) {
                            return;
                        }
                        if (handleAuthFailure(error)) {
                            return;
                        }
                        showError(error, null);
                    }
                });
    }

    private void uploadImport(final ApiClient.UploadFile file) {
        showMessage(getString(R.string.import_uploading), null, null);
        final ApiClient client = api();
        Tasks.run(() -> client.importComponents(file),
                new Tasks.Callback<ComponentImportResult>() {
                    @Override
                    public void onSuccess(ComponentImportResult result) {
                        if (!isAlive() || result == null || binding == null) {
                            return;
                        }
                        showImportResult(result);
                        refreshSummary();
                        reload();
                    }

                    @Override
                    public void onError(ApiException error) {
                        if (!isAlive()) {
                            return;
                        }
                        if (handleAuthFailure(error)) {
                            return;
                        }
                        showError(error, () -> uploadImport(file));
                    }
                });
    }

    private void showImportResult(ComponentImportResult result) {
        StringBuilder message = new StringBuilder(getString(
                R.string.import_result_format, result.total, result.created, result.failed));
        List<ComponentImportResult.RowError> errors = result.errorsOrEmpty();
        if (!errors.isEmpty()) {
            message.append("\n\n").append(getString(R.string.import_errors_header));
            int limit = Math.min(errors.size(), 10);
            for (int index = 0; index < limit; index++) {
                ComponentImportResult.RowError error = errors.get(index);
                message.append('\n').append(getString(R.string.import_error_line,
                        error.row, error.message == null ? "" : error.message));
            }
            if (result.errorsTruncated || errors.size() > limit) {
                message.append("\n").append(getString(R.string.import_errors_truncated));
            }
        }
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.import_result_title)
                .setMessage(message)
                .setPositiveButton(R.string.action_ok, null)
                .show();
    }

    private long querySize(Uri uri) {
        try (Cursor cursor = requireContext().getContentResolver().query(uri,
                new String[]{OpenableColumns.SIZE}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(OpenableColumns.SIZE);
                if (index >= 0 && !cursor.isNull(index)) {
                    return cursor.getLong(index);
                }
            }
        } catch (Exception ignored) {
            // 取不到大小就交给读取时的上限保护
        }
        return -1;
    }

    private String displayName(Uri uri) {
        try (Cursor cursor = requireContext().getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (index >= 0) {
                    String name = cursor.getString(index);
                    if (name != null && !name.isEmpty()) {
                        return name;
                    }
                }
            }
        } catch (Exception ignored) {
            // 回退到 URI 末段
        }
        String path = uri.getLastPathSegment();
        return path == null ? "import.xlsx" : path;
    }

    private byte[] readBytes(Uri uri) throws IOException {
        try (InputStream input = requireContext().getContentResolver().openInputStream(uri)) {
            if (input == null) {
                throw new IOException("无法读取所选文件");
            }
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            long total = 0;
            int read;
            while ((read = input.read(chunk)) != -1) {
                total += read;
                if (total > MAX_IMPORT_BYTES) {
                    throw new IOException(getString(R.string.import_file_too_large));
                }
                buffer.write(chunk, 0, read);
            }
            return buffer.toByteArray();
        }
    }

    // ------------------------------------------------------------------ 详情 / 工具

    private void openDetail(Component component) {
        detailLauncher.launch(ComponentDetailActivity.intent(requireContext(), component));
    }

    private void hideKeyboard() {
        if (getActivity() == null) {
            return;
        }
        View focus = getActivity().getCurrentFocus();
        if (focus == null) {
            return;
        }
        InputMethodManager manager =
                (InputMethodManager) getActivity().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (manager != null) {
            manager.hideSoftInputFromWindow(focus.getWindowToken(), 0);
        }
    }

    private static String textOf(EditText editText) {
        return editText.getText() == null ? "" : editText.getText().toString().trim();
    }

    private static final class Summary {
        final int total;
        final int low;
        final int out;

        Summary(int total, int low, int out) {
            this.total = total;
            this.low = low;
            this.out = out;
        }
    }

    private static final class AllResult {
        final List<Component> items;
        final boolean truncated;

        AllResult(List<Component> items, boolean truncated) {
            this.items = items;
            this.truncated = truncated;
        }
    }
}
