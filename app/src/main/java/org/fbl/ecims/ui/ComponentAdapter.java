package org.fbl.ecims.ui;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import org.fbl.ecims.R;
import org.fbl.ecims.databinding.ItemComponentBinding;
import org.fbl.ecims.databinding.ItemLoadingBinding;
import org.fbl.ecims.model.Component;
import org.fbl.ecims.util.Format;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 元件列表适配器；末位可显示「加载更多」页脚。
 * 支持长按进入多选（批量删除）：选中状态由适配器维护，界面通过回调刷新计数。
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
            binding.tvName.setText(Format.text(component.name));
            binding.tvModel.setText(buildModelLine(component));
            binding.tvMeta.setText(buildMetaLine(component));
            binding.tvStock.setText(binding.getRoot().getContext()
                    .getString(R.string.list_stock_format, component.stockQuantity, component.unitOrEmpty()));

            int stockColor = ContextCompat.getColor(binding.getRoot().getContext(),
                    component.lowStock ? R.color.stock_out : R.color.brand_primary);
            binding.tvStock.setTextColor(stockColor);

            binding.chipLowStock.setVisibility(component.lowStock ? View.VISIBLE : View.GONE);

            if (component.storageLocation == null || component.storageLocation.trim().isEmpty()) {
                binding.tvLocation.setVisibility(View.GONE);
            } else {
                binding.tvLocation.setVisibility(View.VISIBLE);
                binding.tvLocation.setText(component.storageLocation);
            }

            boolean selecting = adapter.isSelectionMode();
            binding.checkbox.setVisibility(selecting ? View.VISIBLE : View.GONE);
            binding.checkbox.setChecked(selecting && adapter.isSelected(component.id));

            binding.getRoot().setOnClickListener(view -> adapter.onItemClicked(component));
            binding.getRoot().setOnLongClickListener(view -> adapter.onItemLongClicked(component));
        }

        private static String buildModelLine(Component component) {
            StringBuilder builder = new StringBuilder();
            appendPart(builder, component.modelNumber);
            appendPart(builder, component.manufacturer);
            return builder.length() == 0 ? Format.EMPTY : builder.toString();
        }

        private static String buildMetaLine(Component component) {
            StringBuilder builder = new StringBuilder();
            appendPart(builder, component.categoryPath());
            appendPart(builder, component.pkg);
            appendPart(builder, component.mountTypeDisplay);
            return builder.length() == 0 ? Format.EMPTY : builder.toString();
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
    }

    static class FooterHolder extends RecyclerView.ViewHolder {
        FooterHolder(ItemLoadingBinding binding) {
            super(binding.getRoot());
        }
    }
}
