package org.fbl.ecims.ui;

import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ProgressBar;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.GridLayoutManager;

import com.google.gson.Gson;
import com.google.gson.JsonSyntaxException;
import com.google.gson.reflect.TypeToken;

import org.fbl.ecims.CategoryManageActivity;
import org.fbl.ecims.MainActivity;
import org.fbl.ecims.R;
import org.fbl.ecims.api.ApiClient;
import org.fbl.ecims.api.ApiException;
import org.fbl.ecims.data.LocalCache;
import org.fbl.ecims.databinding.FragmentCategoryBinding;
import org.fbl.ecims.model.Category;
import org.fbl.ecims.model.ComponentQuery;
import org.fbl.ecims.util.Tasks;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 品类页：两列网格（平板横屏四列），每张卡片显示该品类下元件种数；
 * 点卡片 → 元件表按品类筛选；右上角「管理」→ 品类维护。
 */
public class CategoryFragment extends BaseFragment {

    private final Gson gson = new Gson();
    private final List<Category> categories = new ArrayList<>();

    private FragmentCategoryBinding binding;
    private CategoryAdapter adapter;
    private boolean loading;
    private boolean loadedOnce;
    private int generation;

    private final ActivityResultLauncher<Intent> manageLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (binding != null) {
                    load(false);
                    if (getActivity() instanceof MainActivity) {
                        ((MainActivity) getActivity()).refreshHomeCategories();
                    }
                }
            });

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = FragmentCategoryBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        adapter = new CategoryAdapter(category -> {
            if (getActivity() instanceof MainActivity) {
                ((MainActivity) getActivity()).openHomeWithCategory(
                        category.id, category.fullPathOrName());
            }
        });
        int columns = getResources().getInteger(R.integer.category_columns);
        binding.recyclerView.setLayoutManager(new GridLayoutManager(requireContext(), columns));
        binding.recyclerView.setAdapter(adapter);
        binding.swipeRefresh.setOnRefreshListener(() -> load(true));
        binding.btnRetry.setOnClickListener(v -> load(true));
        binding.btnManage.setOnClickListener(v ->
                manageLauncher.launch(CategoryManageActivity.intent(requireContext())));
        load(false);
    }

    @Override
    public void onDestroyView() {
        binding = null;
        adapter = null;
        super.onDestroyView();
    }

    @Override
    public void onShown() {
        if (binding != null && loadedOnce) {
            load(false);
        }
    }

    private void load(boolean fromUser) {
        if (binding == null || loading) {
            return;
        }
        loading = true;
        final int request = ++generation;
        if (!loadedOnce) {
            binding.progressBar.setVisibility(View.VISIBLE);
        }

        if (categories.isEmpty()) {
            loadCachedCategories();
            if (!categories.isEmpty()) {
                renderDisplayed();
            }
        }

        final ApiClient client = api();
        Tasks.run(() -> client.categories(null), new Tasks.Callback<List<Category>>() {
            @Override
            public void onSuccess(List<Category> value) {
                loading = false;
                if (binding == null) {
                    return;
                }
                binding.swipeRefresh.setRefreshing(false);
                binding.progressBar.setVisibility(View.GONE);
                if (!isAlive()) {
                    return;
                }
                categories.clear();
                if (value != null) {
                    categories.addAll(Category.sorted(value));
                }
                loadedOnce = true;
                LocalCache.putCategories(requireContext(), gson.toJson(categories));
                List<Category> displayed = renderDisplayed();
                if (request == generation) {
                    loadCounts(displayed, request);
                }
            }

            @Override
            public void onError(ApiException error) {
                loading = false;
                if (binding == null) {
                    return;
                }
                binding.swipeRefresh.setRefreshing(false);
                binding.progressBar.setVisibility(View.GONE);
                if (!isAlive()) {
                    return;
                }
                if (handleAuthFailure(error)) {
                    return;
                }
                if (adapter.itemCount() == 0) {
                    showEmptyError(error);
                } else {
                    showError(error, () -> load(false));
                }
            }
        });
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
            if (list != null) {
                categories.addAll(list);
            }
        } catch (JsonSyntaxException ignored) {
            // 缓存损坏，忽略
        }
    }

    /** 只展示顶级品类；若数据里全是子品类则退化为全部。 */
    private List<Category> renderDisplayed() {
        List<Category> topLevel = new ArrayList<>();
        for (Category category : categories) {
            if (category.parentId == null) {
                topLevel.add(category);
            }
        }
        if (topLevel.isEmpty()) {
            topLevel.addAll(categories);
        }
        if (binding != null) {
            adapter.submit(topLevel);
            binding.tvTitle.setText(topLevel.isEmpty()
                    ? getString(R.string.title_categories_plain)
                    : getString(R.string.title_categories_format, topLevel.size()));
            updateEmptyState();
        }
        return topLevel;
    }

    private void updateEmptyState() {
        if (binding == null || adapter == null) {
            return;
        }
        boolean empty = adapter.itemCount() == 0;
        binding.emptyView.setVisibility(empty ? View.VISIBLE : View.GONE);
        binding.progressBar.setVisibility(empty && !loadedOnce ? View.VISIBLE : View.GONE);
        if (empty) {
            binding.tvEmptyTitle.setText(R.string.category_empty);
            binding.tvEmptyHint.setText(R.string.category_empty_hint);
            binding.btnRetry.setVisibility(View.GONE);
        }
    }

    private void showEmptyError(ApiException error) {
        if (binding == null) {
            return;
        }
        binding.emptyView.setVisibility(View.VISIBLE);
        binding.tvEmptyTitle.setText(R.string.category_load_failed);
        binding.tvEmptyHint.setText(error == null ? null : error.userMessage());
        binding.btnRetry.setVisibility(View.VISIBLE);
    }

    private void loadCounts(final List<Category> displayed, final int request) {
        if (displayed.isEmpty()) {
            return;
        }
        final ApiClient client = api();
        Tasks.run(() -> {
            Map<Long, Integer> counts = new LinkedHashMap<>();
            for (Category category : displayed) {
                ComponentQuery query = new ComponentQuery();
                query.categoryId = category.id;
                query.pageSize = 1;
                query.page = 1;
                counts.put(category.id, client.components(query).count);
            }
            return counts;
        }, new Tasks.Callback<Map<Long, Integer>>() {
            @Override
            public void onSuccess(Map<Long, Integer> value) {
                if (binding == null || !isAlive() || request != generation) {
                    return;
                }
                adapter.setCounts(value);
            }

            @Override
            public void onError(ApiException error) {
                if (!isAlive() || binding == null) {
                    return;
                }
                if (handleAuthFailure(error)) {
                    return;
                }
                showError(error, () -> loadCounts(displayed, request));
            }
        });
    }
}
