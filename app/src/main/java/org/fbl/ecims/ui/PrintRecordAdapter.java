package org.fbl.ecims.ui;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import org.fbl.ecims.R;
import org.fbl.ecims.databinding.ItemPrintRecordBinding;
import org.fbl.ecims.model.PrintRecord;
import org.fbl.ecims.util.Format;

import java.util.ArrayList;
import java.util.List;

/** 打印记录列表适配器。 */
public class PrintRecordAdapter extends RecyclerView.Adapter<PrintRecordAdapter.Holder> {

    public interface OnRecordClickListener {
        void onRecordClick(PrintRecord record);
    }

    private final List<PrintRecord> items = new ArrayList<>();
    private final OnRecordClickListener listener;

    public PrintRecordAdapter(OnRecordClickListener listener) {
        this.listener = listener;
    }

    public void submit(List<PrintRecord> data) {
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
        return new Holder(ItemPrintRecordBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false));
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

        private final ItemPrintRecordBinding binding;

        Holder(ItemPrintRecordBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        void bind(final PrintRecord record, final OnRecordClickListener listener) {
            Context context = binding.getRoot().getContext();
            binding.tvComponent.setText(Format.text(record.componentName));
            binding.tvModel.setText(Format.text(record.componentModel));

            boolean success = record.success();
            binding.chipStatus.setText(record.statusLabel());
            binding.chipStatus.setTextColor(ContextCompat.getColor(context,
                    success ? R.color.stock_in : R.color.stock_out));
            binding.chipStatus.setChipBackgroundColorResource(success
                    ? R.color.status_success_container : R.color.status_failed_container);

            StringBuilder meta = new StringBuilder();
            if (record.templateName != null && !record.templateName.isEmpty()) {
                meta.append(record.templateName);
            }
            meta.append(meta.length() > 0 ? " · " : "").append(record.copies).append(" 张");
            if (record.printerName != null && !record.printerName.isEmpty()) {
                meta.append(" · ").append(record.printerName);
            }
            binding.tvMeta.setText(meta.toString());
            binding.tvTime.setText(Format.dateTime(record.createdAt));

            if (record.message == null || record.message.trim().isEmpty() || success) {
                binding.tvMessage.setVisibility(View.GONE);
            } else {
                binding.tvMessage.setVisibility(View.VISIBLE);
                binding.tvMessage.setText(record.message);
            }

            binding.getRoot().setOnClickListener(view -> {
                if (listener != null) {
                    listener.onRecordClick(record);
                }
            });
        }
    }
}
