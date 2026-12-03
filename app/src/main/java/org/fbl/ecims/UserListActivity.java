package org.fbl.ecims;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.fbl.ecims.api.ApiException;
import org.fbl.ecims.databinding.ActivityUserListBinding;
import org.fbl.ecims.databinding.DialogUserBinding;
import org.fbl.ecims.model.Page;
import org.fbl.ecims.model.User;
import org.fbl.ecims.ui.UserAdapter;
import org.fbl.ecims.util.Tasks;

import java.util.ArrayList;
import java.util.List;

/** 用户列表 / 创建用户（仅超级用户）。 */
public class UserListActivity extends BaseActivity {

    private ActivityUserListBinding binding;
    private UserAdapter adapter;
    private final List<User> users = new ArrayList<>();
    private int page;
    private int pages = 1;
    private boolean loading;

    public static Intent intent(Context context) {
        return new Intent(context, UserListActivity.class);
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!session.isLoggedIn()) {
            goToLogin();
            return;
        }
        User current = session.user();
        if (current == null || !current.superuser) {
            toast(getString(R.string.error_forbidden));
            finish();
            return;
        }
        binding = ActivityUserListBinding.inflate(getLayoutInflater());
        enableEdgeToEdge();
        setContentView(binding.getRoot());
        applyInsets(binding.getRoot(), false);

        binding.toolbar.setNavigationOnClickListener(view -> finish());
        adapter = new UserAdapter();
        binding.recyclerView.setLayoutManager(new LinearLayoutManager(this));
        binding.recyclerView.setAdapter(adapter);
        binding.recyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                if (dy <= 0 || loading) {
                    return;
                }
                if (!recyclerView.canScrollVertically(1) && page < pages) {
                    loadPage(page + 1, false);
                }
            }
        });
        binding.swipeRefresh.setOnRefreshListener(() -> loadPage(1, true));
        binding.fabCreate.setOnClickListener(view -> showCreateDialog());

        loadPage(1, true);
    }

    private void loadPage(final int targetPage, final boolean replace) {
        if (loading) {
            return;
        }
        loading = true;
        if (replace) {
            binding.swipeRefresh.setRefreshing(true);
        }
        Tasks.run(() -> api().users(targetPage, 20), new Tasks.Callback<Page<User>>() {
            @Override
            public void onSuccess(Page<User> result) {
                loading = false;
                if (!isAlive()) {
                    return;
                }
                binding.swipeRefresh.setRefreshing(false);
                page = result.page;
                pages = Math.max(result.pages, 1);
                if (replace) {
                    users.clear();
                }
                if (result.results != null) {
                    users.addAll(result.results);
                }
                adapter.submit(users);
                binding.emptyView.setVisibility(adapter.itemCount() == 0
                        ? View.VISIBLE : View.GONE);
            }

            @Override
            public void onError(ApiException error) {
                loading = false;
                if (!isAlive()) {
                    return;
                }
                binding.swipeRefresh.setRefreshing(false);
                if (handleAuthFailure(error)) {
                    return;
                }
                showError(error, () -> loadPage(targetPage, replace));
            }
        });
    }

    private void showCreateDialog() {
        final DialogUserBinding dialogBinding = DialogUserBinding.inflate(getLayoutInflater());
        final AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.user_create_title)
                .setView(dialogBinding.getRoot())
                .setPositiveButton(R.string.action_create, null)
                .setNegativeButton(R.string.action_cancel, null)
                .create();
        dialog.setOnShowListener(shown -> {
            Button positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            if (positive != null) {
                positive.setOnClickListener(view -> submitCreate(dialogBinding, dialog));
            }
        });
        dialog.show();
    }

    private void submitCreate(DialogUserBinding dialogBinding, final AlertDialog dialog) {
        dialogBinding.tvError.setVisibility(View.GONE);
        final String username = textOf(dialogBinding.etUsername);
        final String password = textOf(dialogBinding.etPassword);
        final String email = textOf(dialogBinding.etEmail);
        if (username.isEmpty()) {
            showDialogError(dialogBinding, getString(R.string.error_username_required));
            return;
        }
        if (password.isEmpty()) {
            showDialogError(dialogBinding, getString(R.string.error_password_required));
            return;
        }
        final boolean superuser = dialogBinding.switchSuperuser.isChecked();
        final Button positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (positive != null) {
            positive.setEnabled(false);
        }

        Tasks.run(() -> api().createUser(username, password, email, superuser),
                new Tasks.Callback<User>() {
                    @Override
                    public void onSuccess(User value) {
                        if (!isAlive()) {
                            return;
                        }
                        dialog.dismiss();
                        toast(getString(R.string.user_created_format, username));
                        loadPage(1, true);
                    }

                    @Override
                    public void onError(ApiException error) {
                        if (!isAlive()) {
                            return;
                        }
                        if (handleAuthFailure(error)) {
                            return;
                        }
                        if (positive != null) {
                            positive.setEnabled(true);
                        }
                        showDialogError(dialogBinding, error.userMessage());
                    }
                });
    }

    private void showDialogError(DialogUserBinding dialogBinding, String message) {
        dialogBinding.tvError.setText(message);
        dialogBinding.tvError.setVisibility(View.VISIBLE);
    }

    private static String textOf(EditText editText) {
        return editText.getText() == null ? "" : editText.getText().toString().trim();
    }
}
