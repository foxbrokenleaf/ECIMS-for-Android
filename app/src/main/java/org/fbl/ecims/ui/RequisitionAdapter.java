package org.fbl.ecims.ui;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import org.fbl.ecims.R;
import org.fbl.ecims.databinding.ItemRequisitionBinding;
import org.fbl.ecims.databinding.ItemRequisitionFooterBinding;
import org.fbl.ecims.model.Requisition;
import org.fbl.ecims.util.Format;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 申请单列表适配器：状态配色（待审批主色 / 通过绿 / 驳回红 / 取消灰），
 * 末位可显示「加载更多」页脚。
 */
public class RequisitionAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    public interface OnRequisitionClickListener {
        void onRequisitionClick(Requisition requisition);
    }

    public interface OnLoadMoreListener {
        void onLoadMore();
    }

    private static final int TYPE_ITEM = 1;
    private static final int TYPE_FOOTER = 2;

    /** 已取消：灰色（深色模式也保持中性灰，保证可读）。 */
    private static final int COLOR_CANCELED = 0xFF757575;

    private final List<Requisition> items = new ArrayList<>();
    private final OnRequisitionClickListener listener;

    private OnLoadMoreListener loadMoreListener;
    private boolean footerVisible;
    private boolean loadingMore;

    public RequisitionAdapter(OnRequisitionClickListener listener) {
        this.listener = listener;
    }

    public void setOnLoadMoreListener(OnLoadMoreListener loadMoreListener) {
        this.loadMoreListener = loadMoreListener;
    }

    public void submit(List<Requisition> data) {
        items.clear();
        if (data != null) {
            items.addAll(data);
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

    public void setLoadingMore(boolean value) {
        if (loadingMore == value) {
            return;
        }
        loadingMore = value;
        if (footerVisible) {
            notifyItemChanged(items.size());
        }
    }

    public int itemCount() {
        return items.size();
    }

    /** 只读视图，供界面在追加分页时读取当前数据。 */
    public List<Requisition> items() {
        return Collections.unmodifiableList(items);
    }

    /** 状态文字颜色：待审批用 colorPrimary，通过绿，驳回红，其余灰。 */
    public static int statusColor(Context context, String status) {
        if (Requisition.STATUS_PENDING.equals(status)) {
            return ContextCompat.getColor(context, R.color.brand_primary);
        }
        if (Requisition.STATUS_APPROVED.equals(status)) {
            return ContextCompat.getColor(context, R.color.stock_in);
        }
        if (Requisition.STATUS_REJECTED.equals(status)) {
            return ContextCompat.getColor(context, R.color.stock_out);
        }
        return COLOR_CANCELED;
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
            return new FooterHolder(ItemRequisitionFooterBinding.inflate(inflater, parent, false));
        }
        return new RequisitionHolder(ItemRequisitionBinding.inflate(inflater, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        if (holder instanceof RequisitionHolder) {
            ((RequisitionHolder) holder).bind(items.get(position), listener);
        } else if (holder instanceof FooterHolder) {
            ((FooterHolder) holder).bind(loadingMore, loadMoreListener);
        }
    }

    static class RequisitionHolder extends RecyclerView.ViewHolder {

        private final ItemRequisitionBinding binding;

        RequisitionHolder(ItemRequisitionBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        void bind(final Requisition requisition, final OnRequisitionClickListener listener) {
            Context context = binding.getRoot().getContext();
            binding.tvNumber.setText(Format.text(requisition.number()));
            binding.tvStatus.setText(requisition.statusLabel());
            binding.tvStatus.setTextColor(statusColor(context, requisition.status));
            binding.tvItem.setText(Format.text(requisition.componentLabel()));
            binding.tvMeta.setText(context.getString(R.string.req_item_meta_format,
                    requisition.quantity, Format.text(requisition.applicant)));
            binding.tvTime.setText(context.getString(R.string.req_item_time_format,
                    Format.dateTime(requisition.createdAt)));

            binding.getRoot().setOnClickListener(view -> {
                if (listener != null) {
                    listener.onRequisitionClick(requisition);
                }
            });
        }
    }

    static class FooterHolder extends RecyclerView.ViewHolder {

        private final ItemRequisitionFooterBinding binding;

        FooterHolder(ItemRequisitionFooterBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        void bind(boolean loadingMore, final OnLoadMoreListener listener) {
            binding.btnLoadMore.setEnabled(!loadingMore);
            binding.btnLoadMore.setText(loadingMore
                    ? R.string.req_loading_more : R.string.req_load_more);
            binding.btnLoadMore.setOnClickListener(view -> {
                if (listener != null) {
                    listener.onLoadMore();
                }
            });
        }
    }
}
