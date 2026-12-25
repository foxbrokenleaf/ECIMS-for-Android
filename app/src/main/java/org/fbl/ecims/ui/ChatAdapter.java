package org.fbl.ecims.ui;

import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import org.fbl.ecims.databinding.ItemChatBotBinding;
import org.fbl.ecims.databinding.ItemChatUserBinding;
import org.fbl.ecims.util.ThemeColors;

import java.util.ArrayList;
import java.util.List;

/** 对话消息流：用户气泡右对齐、助手气泡通栏，失败/思考中使用不同字色。 */
public class ChatAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    private static final int TYPE_USER = 1;
    private static final int TYPE_BOT = 2;

    private final List<ChatMessage> items = new ArrayList<>();

    public void submit(List<ChatMessage> data) {
        items.clear();
        if (data != null) {
            items.addAll(data);
        }
        notifyDataSetChanged();
    }

    public void append(ChatMessage message) {
        items.add(message);
        notifyItemInserted(items.size() - 1);
    }

    public int itemCount() {
        return items.size();
    }

    @Override
    public int getItemViewType(int position) {
        return ChatMessage.ROLE_USER.equals(items.get(position).role) ? TYPE_USER : TYPE_BOT;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inflater = LayoutInflater.from(parent.getContext());
        if (viewType == TYPE_USER) {
            return new UserHolder(ItemChatUserBinding.inflate(inflater, parent, false));
        }
        return new BotHolder(ItemChatBotBinding.inflate(inflater, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        ChatMessage message = items.get(position);
        if (holder instanceof UserHolder) {
            ((UserHolder) holder).bind(message);
        } else if (holder instanceof BotHolder) {
            ((BotHolder) holder).bind(message);
        }
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static final class UserHolder extends RecyclerView.ViewHolder {
        private final ItemChatUserBinding binding;

        UserHolder(ItemChatUserBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        void bind(ChatMessage message) {
            binding.tvMessage.setText(message.content == null ? "" : message.content);
        }
    }

    static final class BotHolder extends RecyclerView.ViewHolder {
        private final ItemChatBotBinding binding;

        BotHolder(ItemChatBotBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        void bind(ChatMessage message) {
            binding.tvMessage.setText(message.content == null ? "" : message.content);
            if (message.error) {
                binding.tvMessage.setTextColor(ThemeColors.lowFg(binding.getRoot().getContext()));
            } else if (message.pending) {
                binding.tvMessage.setTextColor(ThemeColors.muted(binding.getRoot().getContext()));
            } else {
                binding.tvMessage.setTextColor(ThemeColors.ink(binding.getRoot().getContext()));
            }
        }
    }
}
