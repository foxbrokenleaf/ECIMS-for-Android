package org.fbl.ecims.ui;

import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import org.fbl.ecims.R;
import org.fbl.ecims.databinding.ItemCategoryBinding;
import org.fbl.ecims.model.Category;
import org.fbl.ecims.util.CategoryBadge;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 品类网格：缩写方块 + 名称 + 该品类下的元件数。 */
public class CategoryAdapter extends RecyclerView.Adapter<CategoryAdapter.Holder> {

    public interface OnCategoryClickListener {
        void onCategoryClick(Category category);
    }

    private final List<Category> items = new ArrayList<>();
    private final Map<Long, Integer> counts = new HashMap<>();
    private final OnCategoryClickListener listener;

    public CategoryAdapter(OnCategoryClickListener listener) {
        this.listener = listener;
    }

    public void submit(List<Category> data) {
        items.clear();
        if (data != null) {
            items.addAll(data);
        }
        notifyDataSetChanged();
    }

    public void setCounts(Map<Long, Integer> values) {
        counts.clear();
        if (values != null) {
            counts.putAll(values);
        }
        notifyDataSetChanged();
    }

    public int itemCount() {
        return items.size();
    }

    public List<Category> items() {
        return items;
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemCategoryBinding binding = ItemCategoryBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false);
        return new Holder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        holder.bind(items.get(position), counts.get(items.get(position).id), listener);
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static final class Holder extends RecyclerView.ViewHolder {
        private final ItemCategoryBinding binding;

        Holder(ItemCategoryBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        void bind(final Category category, Integer count, final OnCategoryClickListener listener) {
            String name = category.name == null ? category.fullPathOrName() : category.name;
            binding.tvBadge.setText(CategoryBadge.label(name));
            binding.tvName.setText(name);
            if (count == null) {
                binding.tvCount.setText(R.string.category_count_unknown_format);
            } else {
                binding.tvCount.setText(binding.getRoot().getContext()
                        .getString(R.string.category_count_format, count));
            }
            binding.getRoot().setOnClickListener(view -> {
                if (listener != null) {
                    listener.onCategoryClick(category);
                }
            });
        }
    }
}
