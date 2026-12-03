package org.fbl.ecims.ui;

import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import org.fbl.ecims.databinding.ItemUserBinding;
import org.fbl.ecims.model.User;
import org.fbl.ecims.util.Format;

import java.util.ArrayList;
import java.util.List;

/** 用户列表适配器（超级用户可见）。 */
public class UserAdapter extends RecyclerView.Adapter<UserAdapter.Holder> {

    private final List<User> items = new ArrayList<>();

    public void submit(List<User> data) {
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
        return new Holder(ItemUserBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        holder.bind(items.get(position));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class Holder extends RecyclerView.ViewHolder {

        private final ItemUserBinding binding;

        Holder(ItemUserBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        void bind(User user) {
            binding.tvUsername.setText(Format.text(user.username));

            if (user.superuser) {
                binding.chipRole.setVisibility(android.view.View.VISIBLE);
                binding.chipRole.setText(org.fbl.ecims.R.string.role_superuser);
            } else if (user.staff) {
                binding.chipRole.setVisibility(android.view.View.VISIBLE);
                binding.chipRole.setText(org.fbl.ecims.R.string.role_staff);
            } else {
                binding.chipRole.setVisibility(android.view.View.GONE);
            }

            if (user.email == null || user.email.trim().isEmpty()) {
                binding.tvEmail.setVisibility(android.view.View.GONE);
            } else {
                binding.tvEmail.setVisibility(android.view.View.VISIBLE);
                binding.tvEmail.setText(user.email);
            }

            binding.tvMeta.setText(binding.getRoot().getContext().getString(
                    org.fbl.ecims.R.string.user_last_login_format,
                    Format.dateTime(user.lastLogin)));
        }
    }
}
