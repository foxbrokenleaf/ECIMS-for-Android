package org.fbl.ecims.ui;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import org.fbl.ecims.R;
import org.fbl.ecims.data.AppSettings;
import org.fbl.ecims.databinding.ItemComponentBinding;
import org.fbl.ecims.databinding.ItemLoadingBinding;
import org.fbl.ecims.model.Component;
import org.fbl.ecims.util.Format;
import org.fbl.ecims.util.ThemeColors;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 元件表适配器。
 * 手机显示 3 列（名称/规格、库位、库存），横屏平板追加编号、状态、更新时间；
 * 长按进入多选（批量删除）；末位可显示「加载更多」页脚。
 */
public class ComponentAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    public interface OnComponentClickListener {
        void onComponentClick(Component component);
    }

    public interface OnComponentLongClickListener {
        void onComponentLongClick(Component component);
    }

    private static final int TYPE_ITEM = 1;
    private static final int TYPE_FOOTER = 2;

    private final List<Component> items = new ArrayList<>();
    private final OnComponentClickListener listener;
    private final OnComponentLongClickListener longClickListener;
    private final Set<Long> selectedIds = new LinkedHashSet<>();

    private boolean footerVisible;
    private boolean selectionMode;
    private Runnable selectionChanged;

    public ComponentAdapter(OnComponentClickListener listener) {
        this(listener, null);
    }

    public ComponentAdapter(OnComponentClickListener listener,
                            OnComponentLongClickListener longClickListener) {
        this.listener = listener;
        this.longClickListener = longClickListener;
    }

    public void setOnSelectionChanged(Runnable callback) {
        this.selectionChanged = callback;
    }

    public void submit(List<Component> data) {
        items.clear();
        if (data != null) {
            items.addAll(data);
        }
        if (selectionMode) {
            Set<Long> present = new HashSet<>();
            for (Component component : items) {
                present.add(component.id);
            }
            selectedIds.retainAll(present);
            notifySelectionChanged();
        }
        notifyDataSetChanged();
    }

    public void setFooterVisible(boolean visible) {
        if (footerVisible == visible) {
            return;
        }
        footerVisible = visible;
        notifyDataSetChanged();
    }

    public int itemCount() {
        return items.size();
    }

    /** 只读视图，供界面在追加分页时读取当前数据。 */
    public List<Component> items() {
        return Collections.unmodifiableList(items);
    }

    /** 详情页登记出入库后回写列表里的同一条数据。 */
    public void replace(Component updated) {
        if (updated == null) {
            return;
        }
        for (int index = 0; index < items.size(); index++) {
            if (items.get(index).id == updated.id) {
                items.set(index, updated);
                notifyItemChanged(index);
                return;
            }
        }
    }

    /** 元件被删除后从列表移除。 */
    public void remove(long componentId) {
        for (int index = 0; index < items.size(); index++) {
            if (items.get(index).id == componentId) {
                items.remove(index);
                selectedIds.remove(componentId);
                notifyItemRemoved(index);
                notifySelectionChanged();
                return;
            }
        }
    }

    // ------------------------------------------------------------------ 多选

    public boolean isSelectionMode() {
        return selectionMode;
    }

    public void setSelectionMode(boolean enabled) {
        if (selectionMode == enabled) {
            return;
        }
        selectionMode = enabled;
        if (!enabled) {
            selectedIds.clear();
        }
        notifyDataSetChanged();
        notifySelectionChanged();
    }

    public void toggleSelection(long componentId) {
        if (selectedIds.contains(componentId)) {
            selectedIds.remove(componentId);
        } else {
            selectedIds.add(componentId);
        }
        notifyDataSetChanged();
        notifySelectionChanged();
    }

    public int selectedCount() {
        return selectedIds.size();
    }

    public boolean isSelected(long componentId) {
        return selectedIds.contains(componentId);
    }

    public List<Long> selectedIds() {
        return new ArrayList<>(selectedIds);
    }

    public void clearSelection() {
        selectedIds.clear();
        notifyDataSetChanged();
        notifySelectionChanged();
    }

    private void notifySelectionChanged() {
        if (selectionChanged != null) {
            selectionChanged.run();
        }
    }

    @Override
    public int getItemViewType(int position) {
        return position < items.size() ? TYPE_ITEM : TYPE_FOOTER;
    }

    @Override
    public int getItemCount() {
        return items.size() + (footerVisible ? 1 : 0);
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inflater = LayoutInflater.from(parent.getContext());
        if (viewType == TYPE_FOOTER) {
            return new FooterHolder(ItemLoadingBinding.inflate(inflater, parent, false));
        }
        return new ComponentHolder(ItemComponentBinding.inflate(inflater, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        if (holder instanceof ComponentHolder) {
            ((ComponentHolder) holder).bind(items.get(position), this);
        }
    }

    private void onItemClicked(Component component) {
        if (selectionMode) {
            toggleSelection(component.id);
            return;
        }
        if (listener != null) {
            listener.onComponentClick(component);
        }
    }

    private boolean onItemLongClicked(Component component) {
        if (!selectionMode && longClickListener != null) {
            longClickListener.onComponentLongClick(component);
            return true;
        }
        if (selectionMode) {
            toggleSelection(component.id);
            return true;
        }
        return false;
    }

    static class ComponentHolder extends RecyclerView.ViewHolder {

        private final ItemComponentBinding binding;

        ComponentHolder(ItemComponentBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        void bind(final Component component, final ComponentAdapter adapter) {
            Context context = binding.getRoot().getContext();
            Resources resources = context.getResources();
            boolean wide = resources.getBoolean(R.bool.wide_screen);
            boolean compact = AppSettings.compact(context);

            binding.tvName.setText(nameOrModel(component));
            binding.tvSpec.setText(buildSpecLine(component));
            binding.tvLocation.setText(Format.text(component.storageLocation));
            binding.tvCode.setText(Format.text(component.modelNumber));
            binding.tvStock.setText(String.valueOf(component.stockQuantity));
            binding.tvStockUnit.setText(component.unitOrEmpty());
            binding.tvStockUnit.setVisibility(component.unitOrEmpty().isEmpty()
                    ? View.GONE : View.VISIBLE);
            binding.tvTime.setText(Format.shortDateTime(component.updatedAt));

            int ink = ThemeColors.ink(context);
            int accent = ThemeColors.accent(context);
            int muted = ThemeColors.muted(context);
            int stockColor = component.stockQuantity <= 0
                    ? muted : (component.lowStock ? accent : ink);
            binding.tvStock.setTextColor(stockColor);

            binding.tvCode.setVisibility(wide ? View.VISIBLE : View.GONE);
            binding.statusContainer.setVisibility(wide ? View.VISIBLE : View.GONE);
            binding.tvTime.setVisibility(wide ? View.VISIBLE : View.GONE);
            bindStatus(component);

            // 紧凑模式：缩短行高与上下留白
            int minHeight = resources.getDimensionPixelSize(R.dimen.list_row_min_height);
            int verticalPadding = resources.getDimensionPixelSize(R.dimen.list_row_padding_vertical);
            if (compact) {
                minHeight = Math.max(minHeight - dp(resources, 12), dp(resources, 44));
                verticalPadding = dp(resources, 5);
            }
            binding.getRoot().setMinimumHeight(minHeight);
            binding.getRoot().setPadding(
                    binding.getRoot().getPaddingLeft(), verticalPadding,
                    binding.getRoot().getPaddingRight(), verticalPadding);

            boolean selecting = adapter.isSelectionMode();
            binding.checkbox.setVisibility(selecting ? View.VISIBLE : View.GONE);
            binding.checkbox.setChecked(selecting && adapter.isSelected(component.id));

            binding.getRoot().setContentDescription(buildAccessibility(component));
            binding.getRoot().setOnClickListener(view -> adapter.onItemClicked(component));
            binding.getRoot().setOnLongClickListener(view -> adapter.onItemLongClicked(component));
        }

        private void bindStatus(Component component) {
            TextView status = binding.tvStatus;
            if (component.stockQuantity <= 0) {
                status.setText(R.string.status_out);
                status.setBackgroundResource(R.drawable.bg_pill_out);
                status.setTextColor(ThemeColors.outFg(binding.getRoot().getContext()));
            } else if (component.lowStock) {
                status.setText(R.string.status_low);
                status.setBackgroundResource(R.drawable.bg_pill_low);
                status.setTextColor(ThemeColors.lowFg(binding.getRoot().getContext()));
            } else {
                status.setText(R.string.status_ok);
                status.setBackgroundResource(R.drawable.bg_pill_ok);
                status.setTextColor(ThemeColors.okFg(binding.getRoot().getContext()));
            }
            status.setTypeface(Typeface.DEFAULT_BOLD);
        }

        private static String nameOrModel(Component component) {
            if (component.name != null && !component.name.trim().isEmpty()) {
                return component.name.trim();
            }
            if (component.modelNumber != null && !component.modelNumber.trim().isEmpty()) {
                return component.modelNumber.trim();
            }
            return Format.EMPTY;
        }

        /**
         * 表格第二行：封装 · 参数值 · 精度（缺失时退到型号 / 品类），与设计稿一致。
         */
        private static String buildSpecLine(Component component) {
            StringBuilder builder = new StringBuilder();
            appendPart(builder, component.pkg);
            appendPart(builder, component.value);
            appendPart(builder, component.tolerance);
            if (builder.length() == 0) {
                appendPart(builder, component.modelNumber);
            }
            if (builder.length() == 0) {
                appendPart(builder, component.categoryPath());
            }
            return builder.length() == 0 ? Format.EMPTY : builder.toString();
        }

        private static String buildAccessibility(Component component) {
            StringBuilder builder = new StringBuilder();
            builder.append(nameOrModel(component));
            String spec = buildSpecLine(component);
            if (!Format.EMPTY.equals(spec)) {
                builder.append(' ').append(spec);
            }
            builder.append(' ').append(component.stockQuantity);
            if (!component.unitOrEmpty().isEmpty()) {
                builder.append(' ').append(component.unitOrEmpty());
            }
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

        private static int dp(Resources resources, int value) {
            return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP,
                    value, resources.getDisplayMetrics()));
        }
    }

    static class FooterHolder extends RecyclerView.ViewHolder {
        FooterHolder(ItemLoadingBinding binding) {
            super(binding.getRoot());
        }
    }
}
