package org.fbl.ecims.ui;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import org.fbl.ecims.R;
import org.fbl.ecims.databinding.ItemStockRecordBinding;
import org.fbl.ecims.model.StockRecord;
import org.fbl.ecims.util.Format;

import java.util.ArrayList;
import java.util.List;

/** 库存流水适配器（详情页）。 */
public class StockRecordAdapter extends RecyclerView.Adapter<StockRecordAdapter.Holder> {

    public interface OnRecordClickListener {
        void onRecordClick(StockRecord record);
    }

    private final List<StockRecord> items = new ArrayList<>();
    private final OnRecordClickListener listener;

    public StockRecordAdapter(OnRecordClickListener listener) {
        this.listener = listener;
    }

    public void submit(List<StockRecord> data) {
        items.clear();
        if (data != null) {
            items.addAll(data);
        }
        notifyDataSetChanged();
    }

    public int itemCount() {
        return items.size();
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemStockRecordBinding binding = ItemStockRecordBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false);
        return new Holder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        holder.bind(items.get(position), listener);
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class Holder extends RecyclerView.ViewHolder {

        private final ItemStockRecordBinding binding;

        Holder(ItemStockRecordBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        void bind(final StockRecord record, final OnRecordClickListener listener) {
            Context context = binding.getRoot().getContext();
            binding.tvType.setText(record.typeLabel());
            binding.tvQty.setText(Format.signed(record.quantity));
            binding.tvQty.setTextColor(ContextCompat.getColor(context,
                    record.isIncoming() ? R.color.stock_in : R.color.stock_out));
            binding.tvType.setTextColor(ContextCompat.getColor(context,
                    record.isIncoming() ? R.color.stock_in : R.color.stock_out));
            binding.tvTime.setText(Format.dateTime(record.createdAt));

            StringBuilder meta = new StringBuilder(context.getString(
                    R.string.record_after_format, record.quantityAfter));
            if (record.unitPrice != null && !record.unitPrice.trim().isEmpty()) {
                meta.append(" · ").append(Format.money(record.unitPrice));
            }
            if (record.operator != null && !record.operator.trim().isEmpty()) {
                meta.append(" · ").append(record.operator);
            }
            binding.tvMeta.setText(meta.toString());

            if (record.remark == null || record.remark.trim().isEmpty()) {
                binding.tvRemark.setVisibility(View.GONE);
            } else {
                binding.tvRemark.setVisibility(View.VISIBLE);
                binding.tvRemark.setText(record.remark);
            }

            binding.getRoot().setOnClickListener(view -> {
                if (listener != null) {
                    listener.onRecordClick(record);
                }
            });
        }
    }
}
