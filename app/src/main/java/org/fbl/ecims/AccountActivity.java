package org.fbl.ecims;

import android.os.Bundle;
import android.widget.EditText;

import androidx.annotation.Nullable;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.fbl.ecims.api.ApiException;
import org.fbl.ecims.data.LocalCache;
import org.fbl.ecims.databinding.ActivityAccountBinding;
import org.fbl.ecims.databinding.DialogServerBinding;
import org.fbl.ecims.model.Dashboard;
import org.fbl.ecims.model.User;
import org.fbl.ecims.util.Format;
import org.fbl.ecims.util.ServerUrls;
import org.fbl.ecims.util.Tasks;

import java.util.List;

/** 账号与设置：当前用户、令牌有效期、服务器地址、缓存、退出登录。 */
public class AccountActivity extends BaseActivity {

    private ActivityAccountBinding binding;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!session.isLoggedIn()) {
            goToLogin();
            return;
        }
        binding = ActivityAccountBinding.inflate(getLayoutInflater());
        enableEdgeToEdge();
        setContentView(binding.getRoot());
        applyInsets(binding.getRoot(), false);

        binding.toolbar.setNavigationOnClickListener(view -> finish());
        binding.tvVersion.setText(getString(R.string.version_format, BuildConfig.VERSION_NAME));

        binding.btnRefresh.setOnClickListener(view -> loadUser());
        binding.btnChangeServer.setOnClickListener(view -> showServerDialog());
        binding.btnUsers.setOnClickListener(view -> startActivity(UserListActivity.intent(this)));
        binding.btnClearCache.setOnClickListener(view -> {
            LocalCache.clear(this);
            toast(getString(R.string.cache_cleared));
        });
        binding.btnLogout.setOnClickListener(view -> confirmLogout());

        binding.tvServer.setText(session.serverUrl());
        renderUser(session.user());
        renderTokenExpiry();
        loadUser();
        loadDashboard();
    }

    private void loadDashboard() {
        Tasks.run(() -> api().dashboard(), new Tasks.Callback<Dashboard>() {
            @Override
            public void onSuccess(Dashboard value) {
                if (!isAlive() || value == null) {
                    return;
                }
                renderDashboard(value);
            }

            @Override
            public void onError(ApiException error) {
                // 概览不是关键数据，失败时静默
            }
        });
    }

    private void renderDashboard(Dashboard dashboard) {
        User user = session.user();
        boolean superuser = user != null && user.superuser;
        binding.btnUsers.setVisibility(superuser
                ? android.view.View.VISIBLE : android.view.View.GONE);

        StringBuilder text = new StringBuilder(
                getString(R.string.dashboard_users_format, dashboard.userCount));
        if (superuser) {
            List<User> managed = dashboard.managedUsersOrEmpty();
            if (!managed.isEmpty()) {
                StringBuilder names = new StringBuilder();
                for (int index = 0; index < managed.size() && index < 5; index++) {
                    if (names.length() > 0) {
                        names.append("、");
                    }
                    names.append(managed.get(index).username);
                }
                if (managed.size() > 5) {
                    names.append(" 等 ").append(managed.size()).append(" 人");
                }
                text.append('\n').append(getString(R.string.dashboard_recent_format, names));
            }
        }
        binding.tvDashboard.setText(text.toString());
        binding.tvDashboard.setVisibility(android.view.View.VISIBLE);
    }

    private void loadUser() {
        binding.btnRefresh.setEnabled(false);
        Tasks.run(() -> api().me(), new Tasks.Callback<User>() {
            @Override
            public void onSuccess(User value) {
                if (!isAlive()) {
                    return;
                }
                binding.btnRefresh.setEnabled(true);
                if (value == null) {
                    return;
                }
                session.saveUser(value);
                renderUser(value);
            }

            @Override
            public void onError(ApiException error) {
                if (!isAlive()) {
                    return;
                }
                binding.btnRefresh.setEnabled(true);
                if (handleAuthFailure(error)) {
                    return;
                }
                showError(error, AccountActivity.this::loadUser);
            }
        });
    }

    private void renderUser(@Nullable User user) {
        String username = user == null ? session.lastUsername() : user.username;
        binding.tvUsername.setText(Format.text(username));

        if (user == null || user.email == null || user.email.trim().isEmpty()) {
            binding.tvEmail.setVisibility(android.view.View.GONE);
        } else {
            binding.tvEmail.setVisibility(android.view.View.VISIBLE);
            binding.tvEmail.setText(user.email);
        }

        if (user == null) {
            binding.tvRole.setText(R.string.role_user);
        } else if (user.superuser) {
            binding.tvRole.setText(R.string.role_superuser);
        } else if (user.staff) {
            binding.tvRole.setText(R.string.role_staff);
        } else {
            binding.tvRole.setText(R.string.role_user);
        }

        String lastLogin = user == null ? null : user.lastLogin;
        binding.tvLastLogin.setText(getString(R.string.account_last_login,
                Format.dateTime(lastLogin)));
    }

    private void renderTokenExpiry() {
        String raw = session.expiresAtRaw();
        String value = raw == null || raw.trim().isEmpty()
                ? getString(R.string.account_token_never)
                : Format.dateTime(raw);
        binding.tvExpires.setText(getString(R.string.account_token_expire, value));
    }

    private void showServerDialog() {
        final DialogServerBinding dialogBinding = DialogServerBinding.inflate(getLayoutInflater());
        dialogBinding.etServer.setText(session.serverUrl());
        if (dialogBinding.etServer.getText() != null) {
            dialogBinding.etServer.setSelection(dialogBinding.etServer.getText().length());
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.action_change_server)
                .setView(dialogBinding.getRoot())
                .setPositiveButton(R.string.action_ok, (dialog, which) -> {
                    String normalized = ServerUrls.normalize(textOf(dialogBinding.etServer));
                    if (normalized == null) {
                        toast(getString(R.string.error_server_invalid));
                        return;
                    }
                    if (normalized.equals(session.serverUrl())) {
                        return;
                    }
                    session.setServerUrl(normalized);
                    // token 属于旧服务器，必须重新登录
                    session.clearAuth();
                    toast(getString(R.string.server_changed_relogin));
                    goToLogin();
                })
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    private void confirmLogout() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.logout_title)
                .setMessage(R.string.logout_message)
                .setPositiveButton(R.string.action_logout, (dialog, which) -> logout())
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    private void logout() {
        binding.btnLogout.setEnabled(false);
        Tasks.run(() -> {
            try {
                api().logout();
            } catch (ApiException ignored) {
                // 服务端已失效/断网时也要清理本地登录态
            }
            return Boolean.TRUE;
        }, new Tasks.Callback<Boolean>() {
            @Override
            public void onSuccess(Boolean value) {
                finishLogout();
            }

            @Override
            public void onError(ApiException error) {
                finishLogout();
            }
        });
    }

    private void finishLogout() {
        if (!isAlive()) {
            return;
        }
        session.clearAuth();
        toast(getString(R.string.logout_done));
        goToLogin();
    }

    private static String textOf(EditText editText) {
        return editText.getText() == null ? "" : editText.getText().toString().trim();
    }
}
