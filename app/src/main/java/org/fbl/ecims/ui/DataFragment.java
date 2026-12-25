package org.fbl.ecims.ui;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.LinearInterpolator;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import org.fbl.ecims.R;
import org.fbl.ecims.api.ApiClient;
import org.fbl.ecims.api.ApiException;
import org.fbl.ecims.databinding.FragmentDataBinding;
import org.fbl.ecims.model.Component;
import org.fbl.ecims.model.ComponentQuery;
import org.fbl.ecims.model.Page;
import org.fbl.ecims.util.Format;
import org.fbl.ecims.util.Tasks;
import org.fbl.ecims.util.ThemeColors;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 数据可视化：KPI、各类元件数柱状图、各类库存健康度。
 *
 * <p>API 没有全站库存流水接口，因此设计稿的「近 7 天出入库」改用
 * 「各类元件数（种）」的真实数据；库存总量通过分页拉取全部元件求和。</p>
 */
public class DataFragment extends BaseFragment {

    private static final int MAX_PAGES = 50;
    private static final int CHART_LIMIT = 7;
    private static final int HEALTH_LIMIT = 5;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private FragmentDataBinding binding;
    private boolean loading;
    private boolean loadedOnce;
    private int loadToken;
    private ObjectAnimator refreshAnimator;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = FragmentDataBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        binding.btnRefresh.setOnClickListener(v -> load());
        binding.btnRetry.setOnClickListener(v -> load());
        if (loading) {
            binding.tvDataStatus.setVisibility(View.VISIBLE);
            binding.tvDataStatus.setText(R.string.data_loading);
            binding.btnRefresh.setEnabled(false);
            binding.btnRefresh.setAlpha(0.5f);
            binding.btnRefresh.setContentDescription(getString(R.string.data_refreshing_desc));
            startRefreshAnimation();
        } else {
            load();
        }
    }

    @Override
    public void onDestroyView() {
        if (refreshAnimator != null) {
            refreshAnimator.cancel();
            refreshAnimator = null;
        }
        mainHandler.removeCallbacksAndMessages(null);
        binding = null;
        super.onDestroyView();
    }

    @Override
    public void onShown() {
        if (binding != null) {
            load();
        }
    }

    private void load() {
        if (binding == null || loading) {
            return;
        }
        loading = true;
        final int token = ++loadToken;
        if (!loadedOnce) {
            binding.scrollView.setVisibility(View.GONE);
            binding.emptyView.setVisibility(View.GONE);
        }
        // 首次加载显示居中转圈；刷新时保留已有数据，只让顶部刷新图标旋转并显示进度
        binding.progressBar.setVisibility(loadedOnce ? View.GONE : View.VISIBLE);
        binding.tvDataStatus.setVisibility(View.VISIBLE);
        binding.tvDataStatus.setText(R.string.data_loading);
        binding.btnRefresh.setEnabled(false);
        binding.btnRefresh.setAlpha(0.5f);
        binding.btnRefresh.setContentDescription(getString(R.string.data_refreshing_desc));
        startRefreshAnimation();

        final ApiClient client = api();
        Tasks.run(() -> collect(client, (loaded, total) -> mainHandler.post(() -> {
            if (binding == null || !isAlive() || token != loadToken) {
                return;
            }
            binding.tvDataStatus.setText(total > 0
                    ? getString(R.string.data_loading_progress_format, loaded, total)
                    : getString(R.string.data_loading));
        })), new Tasks.Callback<DataResult>() {
            @Override
            public void onSuccess(DataResult result) {
                loading = false;
                if (binding == null) {
                    return;
                }
                finishLoadingUi();
                if (!isAlive() || result == null) {
                    return;
                }
                loadedOnce = true;
                render(result);
                if (result.truncated) {
                    toast(getString(R.string.data_truncated));
                }
            }

            @Override
            public void onError(ApiException error) {
                loading = false;
                if (binding == null) {
                    return;
                }
                finishLoadingUi();
                if (!isAlive()) {
                    return;
                }
                if (handleAuthFailure(error)) {
                    return;
                }
                if (loadedOnce) {
                    showError(error, DataFragment.this::load);
                } else {
                    binding.scrollView.setVisibility(View.GONE);
                    binding.emptyView.setVisibility(View.VISIBLE);
                    binding.tvEmptyTitle.setText(R.string.data_error);
                    binding.tvEmptyHint.setText(error == null ? null : error.userMessage());
                }
            }
        });
    }

    private DataResult collect(ApiClient client, LoadProgress progress) throws ApiException {
        List<Component> all = new ArrayList<>();
        ComponentQuery query = new ComponentQuery();
        query.pageSize = ApiClient.MAX_PAGE_SIZE;
        query.page = 1;
        boolean truncated = false;
        Page<Component> first = client.components(query);
        if (first != null) {
            if (first.results != null) {
                all.addAll(first.results);
            }
            int total = Math.max(first.count, all.size());
            if (progress != null) {
                progress.onProgress(all.size(), total);
            }
            int pages = Math.max(first.pages, 1);
            if (pages > MAX_PAGES) {
                pages = MAX_PAGES;
                truncated = true;
            }
            for (int page = 2; page <= pages; page++) {
                query.page = page;
                Page<Component> next = client.components(query);
                if (next != null && next.results != null) {
                    all.addAll(next.results);
                }
                if (progress != null) {
                    progress.onProgress(all.size(), total);
                }
            }
        }

        long stockTotal = 0;
        int low = 0;
        int out = 0;
        Map<String, int[]> groups = new LinkedHashMap<>();
        for (Component component : all) {
            stockTotal += component.stockQuantity;
            if (component.lowStock) {
                low++;
            }
            if (component.stockQuantity <= 0) {
                out++;
            }
            String root = rootName(component);
            int[] pair = groups.get(root);
            if (pair == null) {
                pair = new int[]{0, 0};
                groups.put(root, pair);
            }
            pair[0]++;
            if (component.lowStock) {
                pair[1]++;
            }
        }

        List<Group> list = new ArrayList<>();
        for (Map.Entry<String, int[]> entry : groups.entrySet()) {
            list.add(new Group(entry.getKey(), entry.getValue()[0], entry.getValue()[1]));
        }
        Collections.sort(list, (left, right) -> {
            int compared = Integer.compare(right.count, left.count);
            return compared != 0 ? compared : left.name.compareTo(right.name);
        });
        return new DataResult(all.size(), stockTotal, low, out, list, truncated);
    }

    private String rootName(Component component) {
        String path = component.category == null ? "" : component.category.fullPathOrName();
        if (path == null || path.trim().isEmpty()) {
            return getString(R.string.data_uncategorized);
        }
        String value = path.trim();
        int slash = value.indexOf('/');
        String root = slash > 0 ? value.substring(0, slash) : value;
        root = root.trim();
        return root.isEmpty() ? getString(R.string.data_uncategorized) : root;
    }

    private void startRefreshAnimation() {
        if (binding == null) {
            return;
        }
        binding.btnRefresh.setRotation(0f);
        if (refreshAnimator == null) {
            refreshAnimator = ObjectAnimator.ofFloat(binding.btnRefresh, "rotation", 0f, 360f);
            refreshAnimator.setDuration(900L);
            refreshAnimator.setRepeatCount(ValueAnimator.INFINITE);
            refreshAnimator.setInterpolator(new LinearInterpolator());
        }
        refreshAnimator.start();
    }

    private void finishLoadingUi() {
        if (binding == null) {
            return;
        }
        if (refreshAnimator != null) {
            refreshAnimator.cancel();
        }
        binding.btnRefresh.setRotation(0f);
        binding.btnRefresh.setEnabled(true);
        binding.btnRefresh.setAlpha(1f);
        binding.btnRefresh.setContentDescription(getString(R.string.data_refresh_desc));
        binding.tvDataStatus.setVisibility(View.GONE);
        binding.progressBar.setVisibility(View.GONE);
    }

    private void render(DataResult result) {
        binding.scrollView.setVisibility(View.VISIBLE);
        binding.emptyView.setVisibility(View.GONE);
        binding.tvKpiTotal.setText(String.valueOf(result.total));
        binding.tvKpiStock.setText(Format.compact(result.stockTotal));
        binding.tvKpiLow.setText(String.valueOf(result.low));
        binding.tvKpiOut.setText(String.valueOf(result.out));

        List<BarChartView.Bar> bars = new ArrayList<>();
        int barCount = Math.min(CHART_LIMIT, result.groups.size());
        for (int index = 0; index < barCount; index++) {
            Group group = result.groups.get(index);
            bars.add(new BarChartView.Bar(chartLabel(group.name), group.count));
        }
        binding.barChart.setBars(bars);
        binding.barChart.setVisibility(bars.isEmpty() ? View.GONE : View.VISIBLE);
        binding.tvChartEmpty.setVisibility(bars.isEmpty() ? View.VISIBLE : View.GONE);

        renderHealth(result);
    }

    private void renderHealth(DataResult result) {
        binding.healthContainer.removeAllViews();
        int count = Math.min(HEALTH_LIMIT, result.groups.size());
        if (count == 0) {
            TextView empty = new TextView(requireContext());
            empty.setText(R.string.data_empty);
            empty.setTextColor(ThemeColors.muted(requireContext()));
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            empty.setPadding(0, dp(10), 0, dp(6));
            binding.healthContainer.addView(empty);
            return;
        }
        for (int index = 0; index < count; index++) {
            Group group = result.groups.get(index);
            binding.healthContainer.addView(buildHealthRow(group, index == 0));
        }
    }

    private View buildHealthRow(Group group, boolean first) {
        LinearLayout row = new LinearLayout(requireContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (!first) {
            rowParams.topMargin = dp(9);
        }
        row.setLayoutParams(rowParams);

        TextView name = new TextView(requireContext());
        name.setText(getString(R.string.data_health_label_format, group.name, group.count));
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        name.setTextColor(ThemeColors.muted(requireContext()));
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        row.addView(name, new LinearLayout.LayoutParams(dp(86), ViewGroup.LayoutParams.WRAP_CONTENT));

        int percent = group.count <= 0 ? 0
                : (int) Math.round((group.count - group.low) * 100.0 / group.count);
        percent = Math.max(0, Math.min(100, percent));
        ProgressBarView bar = new ProgressBarView(requireContext());
        bar.setPercent(percent);
        LinearLayout.LayoutParams barParams = new LinearLayout.LayoutParams(
                0, dp(8), 1f);
        barParams.leftMargin = dp(8);
        barParams.rightMargin = dp(8);
        row.addView(bar, barParams);

        TextView value = new TextView(requireContext());
        value.setText(getString(R.string.data_health_percent_format, percent));
        value.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        value.setTypeface(Typeface.MONOSPACE);
        value.setTextColor(ContextCompat.getColor(requireContext(), R.color.ecims_subtle));
        value.setGravity(Gravity.END);
        row.addView(value, new LinearLayout.LayoutParams(dp(34),
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    /** 图表横轴标签：最多两个字符，避免 7 根柱子互相重叠。 */
    private static String chartLabel(String name) {
        if (name == null) {
            return "";
        }
        String value = name.trim();
        if (value.length() <= 2) {
            return value;
        }
        return value.substring(0, 2);
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                getResources().getDisplayMetrics()));
    }

    private interface LoadProgress {
        void onProgress(int loaded, int total);
    }

    private static final class Group {
        final String name;
        final int count;
        final int low;

        Group(String name, int count, int low) {
            this.name = name;
            this.count = count;
            this.low = low;
        }
    }

    private static final class DataResult {
        final int total;
        final long stockTotal;
        final int low;
        final int out;
        final List<Group> groups;
        final boolean truncated;

        DataResult(int total, long stockTotal, int low, int out,
                   List<Group> groups, boolean truncated) {
            this.total = total;
            this.stockTotal = stockTotal;
            this.low = low;
            this.out = out;
            this.groups = groups;
            this.truncated = truncated;
        }
    }
}
