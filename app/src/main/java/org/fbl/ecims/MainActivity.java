package org.fbl.ecims;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.gson.Gson;
import com.google.gson.JsonSyntaxException;
import com.google.gson.reflect.TypeToken;
import com.journeyapps.barcodescanner.ScanContract;
import com.journeyapps.barcodescanner.ScanIntentResult;
import com.journeyapps.barcodescanner.ScanOptions;

import org.fbl.ecims.api.ApiException;
import org.fbl.ecims.data.LocalCache;
import org.fbl.ecims.databinding.ActivityMainBinding;
import org.fbl.ecims.model.Category;
import org.fbl.ecims.model.Component;
import org.fbl.ecims.model.ComponentQuery;
import org.fbl.ecims.model.Page;
import org.fbl.ecims.model.Requisition;
import org.fbl.ecims.model.User;
import org.fbl.ecims.ui.ComponentAdapter;
import org.fbl.ecims.util.ScanPayload;
import org.fbl.ecims.util.Tasks;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;

/**
 * 元件列表 / 搜索页：关键字（防抖）、品类、安装方式、低库存、分页加载、扫码入口。
 */
public class MainActivity extends BaseActivity {

    private static final long SEARCH_DEBOUNCE_MS = 350L;
    private static final String STATE_KEYWORD = "keyword";
    private static final String STATE_MOUNT_TYPE = "mount_type";
    private static final String STATE_LOW_STOCK = "low_stock";
    private static final String STATE_HAS_STOCK = "has_stock";
    private static final String STATE_CATEGORY_ID = "category_id";
    private static final String STATE_CATEGORY_NAME = "category_name";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Gson gson = new Gson();
    private final List<Category> categories = new ArrayList<>();

    private ActivityMainBinding binding;
    private ComponentAdapter adapter;

    private String keyword = "";
    private Long categoryId;
    private String categoryName;
    private String mountType;
    private boolean lowStock;
    private boolean hasStock;

    private int page;
    private int pages = 1;
    private boolean loading;
    private boolean pendingReload;
    private boolean categoriesLoaded;
    private Runnable pendingCategoryPicker;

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

    private final ActivityResultLauncher<ScanOptions> scanLauncher =
            registerForActivityResult(new ScanContract(), this::handleScanResult);

    private final ActivityResultLauncher<String> cameraPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                if (granted) {
                    startScan();
                } else {
                    toast(getString(R.string.scan_permission_denied));
                }
            });

    /** 详情页返回时把最新元件（库存可能变了）回写到列表。 */
    private final ActivityResultLauncher<Intent> detailLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() != RESULT_OK || result.getData() == null || adapter == null) {
                    return;
                }
                String json = result.getData().getStringExtra(ComponentDetailActivity.RESULT_COMPONENT);
                if (json == null) {
                    return;
                }
                try {
                    Component updated = gson.fromJson(json, Component.class);
                    if (updated == null) {
                        return;
                    }
                    if (updated.active) {
                        adapter.replace(updated);
                    } else {
                        adapter.remove(updated.id);
                    }
                    updateEmptyState(null);
                } catch (JsonSyntaxException ignored) {
                    // 回写失败不影响列表展示
                }
            });

    /** 新增/编辑元件后刷新列表。 */
    private final ActivityResultLauncher<Intent> componentEditorLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == RESULT_OK) {
                    loadPage(1, true);
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!session.isLoggedIn()) {
            goToLogin();
            return;
        }
        binding = ActivityMainBinding.inflate(getLayoutInflater());
        enableEdgeToEdge();
        setContentView(binding.getRoot());
        applyInsets(binding.getRoot(), false);

        adapter = new ComponentAdapter(this::openDetail);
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
        binding.fabScan.setOnClickListener(view -> requestScan());
        binding.btnRetry.setOnClickListener(view -> loadPage(1, true));
        binding.toolbar.inflateMenu(R.menu.menu_main);
        User currentUser = session.user();
        boolean superuser = currentUser != null && currentUser.superuser;
        binding.toolbar.getMenu().findItem(R.id.action_new_component).setVisible(superuser);
        binding.toolbar.getMenu().findItem(R.id.action_users).setVisible(superuser);
        binding.toolbar.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == R.id.action_account) {
                startActivity(new Intent(this, AccountActivity.class));
                return true;
            }
            if (id == R.id.action_scan) {
                requestScan();
                return true;
            }
            if (id == R.id.action_requisitions) {
                startActivity(RequisitionListActivity.intent(this, Requisition.KIND_INBOUND));
                return true;
            }
            if (id == R.id.action_labels) {
                startActivity(LabelHistoryActivity.intent(this));
                return true;
            }
            if (id == R.id.action_categories) {
                startActivity(CategoryManageActivity.intent(this));
                return true;
            }
            if (id == R.id.action_users) {
                startActivity(UserListActivity.intent(this));
                return true;
            }
            if (id == R.id.action_new_component) {
                componentEditorLauncher.launch(ComponentEditActivity.createIntent(this));
                return true;
            }
            return false;
        });

        restoreState(savedInstanceState);
        setupSearch();
        setupFilters();

        ensureCategories();
        loadPage(1, true);
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString(STATE_KEYWORD, keyword);
        outState.putString(STATE_MOUNT_TYPE, mountType);
        outState.putBoolean(STATE_LOW_STOCK, lowStock);
        outState.putBoolean(STATE_HAS_STOCK, hasStock);
        outState.putString(STATE_CATEGORY_NAME, categoryName);
        if (categoryId != null) {
            outState.putLong(STATE_CATEGORY_ID, categoryId);
        }
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(searchRunnable);
        super.onDestroy();
    }

    // ------------------------------------------------------------------ 初始化

    private void restoreState(@Nullable Bundle state) {
        if (state == null) {
            return;
        }
        keyword = state.getString(STATE_KEYWORD, "");
        mountType = state.getString(STATE_MOUNT_TYPE);
        lowStock = state.getBoolean(STATE_LOW_STOCK, false);
        hasStock = state.getBoolean(STATE_HAS_STOCK, false);
        categoryName = state.getString(STATE_CATEGORY_NAME);
        if (state.containsKey(STATE_CATEGORY_ID)) {
            categoryId = state.getLong(STATE_CATEGORY_ID);
        }
        binding.etSearch.setText(keyword);
        binding.etSearch.setSelection(binding.etSearch.getText() == null ? 0 : binding.etSearch.getText().length());
        applyMountChip();
        binding.chipLowStock.setChecked(lowStock);
        binding.chipHasStock.setChecked(hasStock);
        updateCategoryButton();
    }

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
    }

    private void setupFilters() {
        binding.chipAll.setOnCheckedChangeListener((view, checked) -> {
            if (checked) {
                mountType = null;
                reload();
            }
        });
        binding.chipSmd.setOnCheckedChangeListener((view, checked) -> {
            if (checked) {
                mountType = "SMD";
                reload();
            }
        });
        binding.chipTht.setOnCheckedChangeListener((view, checked) -> {
            if (checked) {
                mountType = "THT";
                reload();
            }
        });
        binding.chipOther.setOnCheckedChangeListener((view, checked) -> {
            if (checked) {
                mountType = "OTHER";
                reload();
            }
        });
        binding.chipLowStock.setOnCheckedChangeListener((view, checked) -> {
            lowStock = checked;
            reload();
        });
        binding.chipHasStock.setOnCheckedChangeListener((view, checked) -> {
            hasStock = checked;
            reload();
        });
        binding.btnCategory.setOnClickListener(view -> showCategoryPicker());
    }

    private void applyMountChip() {
        int id = R.id.chipAll;
        if ("SMD".equals(mountType)) {
            id = R.id.chipSmd;
        } else if ("THT".equals(mountType)) {
            id = R.id.chipTht;
        } else if ("OTHER".equals(mountType)) {
            id = R.id.chipOther;
        }
        binding.chipGroupMount.check(id);
    }

    // ------------------------------------------------------------------ 数据加载

    private void reload() {
        handler.removeCallbacks(searchRunnable);
        if (loading) {
            pendingReload = true;
            return;
        }
        loadPage(1, true);
    }

    private boolean isDefaultQuery() {
        return (keyword == null || keyword.isEmpty())
                && categoryId == null
                && mountType == null
                && !lowStock
                && !hasStock;
    }

    private ComponentQuery buildQuery(int targetPage) {
        ComponentQuery query = new ComponentQuery();
        query.keyword = keyword;
        query.categoryId = categoryId;
        query.mountType = mountType;
        query.lowStock = lowStock;
        query.hasStock = hasStock;
        query.page = targetPage;
        query.pageSize = 20;
        return query;
    }

    private void loadPage(final int targetPage, final boolean replace) {
        if (loading) {
            return;
        }
        loading = true;
        if (replace) {
            binding.swipeRefresh.setRefreshing(true);
        }
        adapter.setFooterVisible(!replace && adapter.itemCount() > 0);

        final ComponentQuery query = buildQuery(targetPage);
        Tasks.run(() -> api().components(query), new Tasks.Callback<Page<Component>>() {
            @Override
            public void onSuccess(Page<Component> result) {
                finishLoad();
                if (!isAlive()) {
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
                        LocalCache.putComponents(MainActivity.this, gson.toJson(list));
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
                finishLoad();
                if (!isAlive()) {
                    return;
                }
                if (handleAuthFailure(error)) {
                    return;
                }
                if (replace && adapter.itemCount() == 0 && isDefaultQuery() && showCachedComponents()) {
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

    private void finishLoad() {
        loading = false;
        if (binding != null) {
            binding.swipeRefresh.setRefreshing(false);
            adapter.setFooterVisible(false);
        }
    }

    private void afterLoadFinished() {
        if (pendingReload) {
            pendingReload = false;
            loadPage(1, true);
        }
    }

    private void updateFooter() {
        boolean hasMore = page < pages && adapter.itemCount() > 0;
        adapter.setFooterVisible(hasMore);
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
            binding.tvEmptyTitle.setText(R.string.empty_title);
            binding.tvEmptyHint.setText(R.string.empty_hint);
            binding.btnRetry.setVisibility(View.GONE);
        }
    }

    private boolean showCachedComponents() {
        String cached = LocalCache.components(this);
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

    private void openDetail(Component component) {
        detailLauncher.launch(ComponentDetailActivity.intent(this, component));
    }

    // ------------------------------------------------------------------ 品类

    private void ensureCategories() {
        if (categoriesLoaded && !categories.isEmpty()) {
            return;
        }
        if (categories.isEmpty()) {
            loadCachedCategories();
        }
        Tasks.run(() -> api().categories(null), new Tasks.Callback<List<Category>>() {
            @Override
            public void onSuccess(List<Category> value) {
                if (!isAlive()) {
                    return;
                }
                categories.clear();
                categories.addAll(Category.sorted(value));
                categoriesLoaded = true;
                LocalCache.putCategories(MainActivity.this, gson.toJson(categories));
                if (pendingCategoryPicker != null) {
                    Runnable picker = pendingCategoryPicker;
                    pendingCategoryPicker = null;
                    picker.run();
                }
            }

            @Override
            public void onError(ApiException error) {
                if (!isAlive()) {
                    return;
                }
                categoriesLoaded = categoriesAvailable();
                if (handleAuthFailure(error)) {
                    return;
                }
                if (pendingCategoryPicker != null) {
                    pendingCategoryPicker = null;
                    toast(error.userMessage());
                }
            }
        });
    }

    private void loadCachedCategories() {
        String cached = LocalCache.categories(this);
        if (cached == null) {
            return;
        }
        Type type = new TypeToken<List<Category>>() {
        }.getType();
        try {
            List<Category> list = gson.fromJson(cached, type);
            if (list != null && !list.isEmpty()) {
                categories.addAll(list);
                categoriesLoaded = categoriesAvailable();
            }
        } catch (JsonSyntaxException ignored) {
            // 缓存损坏，忽略
        }
    }

    private boolean categoriesAvailable() {
        return !categories.isEmpty();
    }

    private void showCategoryPicker() {
        if (categories.isEmpty()) {
            toast(getString(R.string.category_loading));
            pendingCategoryPicker = this::showCategoryPicker;
            ensureCategories();
            return;
        }
        final List<String> labels = new ArrayList<>();
        labels.add(getString(R.string.category_all));
        int checked = 0;
        for (int index = 0; index < categories.size(); index++) {
            Category category = categories.get(index);
            labels.add(category.fullPathOrName());
            if (categoryId != null && category.id == categoryId) {
                checked = index + 1;
            }
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.filter_category)
                .setSingleChoiceItems(labels.toArray(new String[0]), checked, (dialog, which) -> {
                    if (which == 0) {
                        categoryId = null;
                        categoryName = null;
                    } else {
                        Category category = categories.get(which - 1);
                        categoryId = category.id;
                        categoryName = category.fullPathOrName();
                    }
                    updateCategoryButton();
                    dialog.dismiss();
                    reload();
                })
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    private void updateCategoryButton() {
        if (categoryId == null) {
            binding.btnCategory.setText(R.string.category_all);
        } else {
            binding.btnCategory.setText(getString(R.string.category_button_format,
                    categoryName == null ? String.valueOf(categoryId) : categoryName));
        }
    }

    // ------------------------------------------------------------------ 扫码

    private void requestScan() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED) {
            startScan();
            return;
        }
        cameraPermissionLauncher.launch(Manifest.permission.CAMERA);
    }

    private void startScan() {
        ScanOptions options = new ScanOptions();
        options.setDesiredBarcodeFormats(
                ScanOptions.QR_CODE,
                ScanOptions.DATA_MATRIX,
                ScanOptions.CODE_128,
                ScanOptions.CODE_39,
                ScanOptions.EAN_13);
        options.setPrompt(getString(R.string.scan_prompt));
        options.setBeepEnabled(false);
        options.setOrientationLocked(false);
        scanLauncher.launch(options);
    }

    private void handleScanResult(@Nullable ScanIntentResult result) {
        if (result == null || result.getContents() == null) {
            return;
        }
        String contents = result.getContents();
        String uid = ScanPayload.extractUid(contents);
        if (uid != null) {
            lookupByUid(uid);
            return;
        }
        String value = ScanPayload.searchKeyword(contents);
        if (value == null) {
            return;
        }
        toast(getString(R.string.scan_invalid));
        binding.etSearch.setText(value);
        binding.etSearch.setSelection(value.length());
    }

    private void lookupByUid(final String uid) {
        binding.swipeRefresh.setRefreshing(true);
        Tasks.run(() -> api().componentByUid(uid), new Tasks.Callback<Component>() {
            @Override
            public void onSuccess(Component value) {
                if (!isAlive()) {
                    return;
                }
                binding.swipeRefresh.setRefreshing(false);
                if (value == null) {
                    toast(getString(R.string.scan_lookup_failed, uid));
                    return;
                }
                openDetail(value);
            }

            @Override
            public void onError(ApiException error) {
                if (!isAlive()) {
                    return;
                }
                binding.swipeRefresh.setRefreshing(false);
                if (handleAuthFailure(error)) {
                    return;
                }
                if ("not_found".equals(error.getCode())) {
                    toast(getString(R.string.scan_lookup_failed, uid));
                } else {
                    showError(error, () -> lookupByUid(uid));
                }
            }
        });
    }

    // ------------------------------------------------------------------ 工具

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
