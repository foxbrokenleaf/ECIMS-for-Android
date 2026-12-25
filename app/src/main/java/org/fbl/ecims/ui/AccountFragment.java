package org.fbl.ecims.ui;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.gson.Gson;

import org.fbl.ecims.AIConfigActivity;
import org.fbl.ecims.BuildConfig;
import org.fbl.ecims.LabelHistoryActivity;
import org.fbl.ecims.LoginActivity;
import org.fbl.ecims.MainActivity;
import org.fbl.ecims.R;
import org.fbl.ecims.RequisitionListActivity;
import org.fbl.ecims.ScanActivity;
import org.fbl.ecims.SettingsActivity;
import org.fbl.ecims.UserListActivity;
import org.fbl.ecims.api.ApiClient;
import org.fbl.ecims.api.ApiException;
import org.fbl.ecims.data.AppSettings;
import org.fbl.ecims.data.LocalCache;
import org.fbl.ecims.databinding.DialogServerBinding;
import org.fbl.ecims.databinding.FragmentAccountBinding;
import org.fbl.ecims.model.Category;
import org.fbl.ecims.model.Component;
import org.fbl.ecims.model.ComponentQuery;
import org.fbl.ecims.model.Page;
import org.fbl.ecims.model.Requisition;
import org.fbl.ecims.model.User;
import org.fbl.ecims.util.Exports;
import org.fbl.ecims.util.Format;
import org.fbl.ecims.util.ServerUrls;
import org.fbl.ecims.util.Tasks;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 账户页：身份信息、同步与备份、扫码设备、库存提醒、数据导出、关于、
 * 设置入口，以及申请单/标签打印/用户管理/AI 配置/服务器等工作台入口。
 */
public class AccountFragment extends BaseFragment {

    private final Gson gson = new Gson();

    private FragmentAccountBinding binding;
    private boolean stateLoading;
    private boolean loggingOut;
    private int lowCount = -1;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = FragmentAccountBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        binding.tvAboutValue.setText(getString(R.string.account_about_value_format,
                BuildConfig.VERSION_NAME));
        binding.tvServerValue.setText(session.serverUrl());
        renderHeader(session.user());
        updateUserRows(session.user());
        updateReminderValue();
        updateScanValue();
        setupClicks();
        loadState();
    }

    @Override
    public void onResume() {
        super.onResume();
        if (binding != null && !isHidden()) {
            updateScanValue();
            loadState();
        }
    }

    @Override
    public void onShown() {
        if (binding == null) {
            return;
        }
        updateScanValue();
        loadState();
    }

    @Override
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }

    private void setupClicks() {
        binding.rowSync.setOnClickListener(view -> showSyncDialog());
        binding.rowScanDevice.setOnClickListener(view ->
                startActivity(new Intent(requireContext(), ScanActivity.class)));
        binding.rowReminder.setOnClickListener(view -> openLowStock());
        binding.rowExport.setOnClickListener(view -> showExportDialog());
        binding.rowAbout.setOnClickListener(view -> showAboutDialog());
        binding.rowSettings.setOnClickListener(view ->
                startActivity(new Intent(requireContext(), SettingsActivity.class)));
        binding.rowRequisitions.setOnClickListener(view ->
                startActivity(RequisitionListActivity.intent(requireContext(),
                        Requisition.KIND_INBOUND)));
        binding.rowLabels.setOnClickListener(view ->
                startActivity(LabelHistoryActivity.intent(requireContext())));
        binding.rowUsers.setOnClickListener(view ->
                startActivity(UserListActivity.intent(requireContext())));
        binding.rowAiConfig.setOnClickListener(view ->
                startActivity(new Intent(requireContext(), AIConfigActivity.class)));
        binding.rowServer.setOnClickListener(view -> showServerDialog());
        binding.btnLogout.setOnClickListener(view -> confirmLogout());
    }

    // ------------------------------------------------------------------ 头部信息

    private void renderHeader(@Nullable User user) {
        if (binding == null) {
            return;
        }
        String username = user == null || user.username == null
                ? session.lastUsername() : user.username;
        if (username == null) {
            username = "";
        }
        username = username.trim();
        String fallback = getString(R.string.account_avatar);
        if (username.isEmpty()) {
            binding.tvAvatar.setText(fallback);
            binding.tvName.setText(fallback);
        } else {
            binding.tvAvatar.setText(username.substring(0, 1).toUpperCase(Locale.ROOT));
            binding.tvName.setText(username);
        }
        String role = user == null ? getString(R.string.account_role_unknown) : user.roleLabel();
        binding.tvSubtitle.setText(getString(R.string.account_subtitle_format,
                role, shortServer(session.serverUrl())));
        binding.tvServerValue.setText(session.serverUrl());
    }

    private void updateUserRows(@Nullable User user) {
        if (binding == null) {
            return;
        }
        boolean superuser = user != null && user.superuser;
        binding.rowUsers.setVisibility(superuser ? View.VISIBLE : View.GONE);
        binding.dividerBeforeUsers.setVisibility(superuser ? View.VISIBLE : View.GONE);
    }

    private static String shortServer(String url) {
        if (url == null) {
            return "";
        }
        String value = url.trim();
        if (value.startsWith("https://")) {
            value = value.substring("https://".length());
        } else if (value.startsWith("http://")) {
            value = value.substring("http://".length());
        }
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        return value;
    }

    private void updateReminderValue() {
        if (binding == null) {
            return;
        }
        if (!AppSettings.notifyLowStock(requireContext())) {
            binding.tvReminderValue.setText(R.string.account_reminders_off_value);
        } else if (lowCount < 0) {
            binding.tvReminderValue.setText(R.string.account_loading_value);
        } else {
            binding.tvReminderValue.setText(getString(
                    R.string.account_reminders_value_format, lowCount));
        }
    }

    private void updateScanValue() {
        if (binding == null) {
            return;
        }
        boolean granted = ContextCompat.checkSelfPermission(requireContext(),
                Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
        binding.tvScanValue.setText(granted
                ? R.string.account_scan_device_value : R.string.account_scan_device_denied);
    }

    private void openLowStock() {
        if (!AppSettings.notifyLowStock(requireContext())) {
            toast(getString(R.string.account_reminder_off));
            return;
        }
        if (lowCount < 0) {
            loadState();
            return;
        }
        if (lowCount == 0) {
            toast(getString(R.string.account_reminder_none));
            return;
        }
        if (getActivity() instanceof MainActivity) {
            ((MainActivity) getActivity()).openHomeLowStock();
        }
    }

    // ------------------------------------------------------------------ 状态加载

    private void loadState() {
        if (binding == null || stateLoading) {
            return;
        }
        stateLoading = true;
        final ApiClient client = api();
        Tasks.run(() -> {
            User me = client.me();
            ComponentQuery query = new ComponentQuery();
            query.page = 1;
            query.pageSize = 1;
            query.lowStock = true;
            int low = client.components(query).count;
            return new State(me, low);
        }, new Tasks.Callback<State>() {
            @Override
            public void onSuccess(State value) {
                stateLoading = false;
                if (!isAlive() || binding == null || value == null) {
                    return;
                }
                if (value.user != null) {
                    session.saveUser(value.user);
                }
                lowCount = value.low;
                renderHeader(value.user == null ? session.user() : value.user);
                updateUserRows(value.user == null ? session.user() : value.user);
                updateReminderValue();
                updateScanValue();
                updateSyncValue();
            }

            @Override
            public void onError(ApiException error) {
                stateLoading = false;
                if (!isAlive() || binding == null) {
                    return;
                }
                if (handleAuthFailure(error)) {
                    return;
                }
                if (lowCount < 0) {
                    showError(error, AccountFragment.this::loadState);
                }
            }
        });
    }

    private void updateSyncValue() {
        if (binding == null) {
            return;
        }
        binding.tvSyncValue.setText(R.string.account_sync_value);
    }

    // ------------------------------------------------------------------ 同步 / 导出

    private void showSyncDialog() {
        String lastSync = formatLastSync();
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.account_sync_dialog_title)
                .setMessage(getString(R.string.account_sync_dialog_message, lastSync))
                .setPositiveButton(R.string.account_sync_now, (dialog, which) -> syncNow())
                .setNeutralButton(R.string.account_clear_cache, (dialog, which) -> {
                    LocalCache.clear(requireContext());
                    toast(getString(R.string.cache_cleared));
                })
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    private String formatLastSync() {
        long millis = AppSettings.lastSyncAt(requireContext());
        if (millis <= 0) {
            return getString(R.string.account_last_sync_never);
        }
        return new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(new Date(millis));
    }

    private void syncNow() {
        showMessage(getString(R.string.account_syncing), null, null);
        final ApiClient client = api();
        Tasks.run(() -> {
            List<Category> categories = client.categories(null);
            ComponentQuery query = new ComponentQuery();
            query.page = 1;
            query.pageSize = 20;
            Page<Component> page = client.components(query);
            return new SyncData(categories, page == null ? new ArrayList<>() : page.results);
        }, new Tasks.Callback<SyncData>() {
            @Override
            public void onSuccess(SyncData value) {
                if (!isAlive() || binding == null || value == null) {
                    return;
                }
                LocalCache.putCategories(requireContext(), gson.toJson(value.categories));
                LocalCache.putComponents(requireContext(), gson.toJson(value.components));
                AppSettings.setLastSyncAt(requireContext(), System.currentTimeMillis());
                toast(getString(R.string.account_sync_done));
                updateSyncValue();
            }

            @Override
            public void onError(ApiException error) {
                if (!isAlive()) {
                    return;
                }
                if (handleAuthFailure(error)) {
                    return;
                }
                showError(error, AccountFragment.this::syncNow);
            }
        });
    }

    private void showExportDialog() {
        String[] items = {
                getString(R.string.account_export_components),
                getString(R.string.account_export_history)
        };
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.account_export_dialog_title)
                .setItems(items, (dialog, which) -> {
                    if (which == 0) {
                        exportFile("/labels/export/components/");
                    } else {
                        exportFile("/labels/history/export/");
                    }
                })
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    private void exportFile(String path) {
        showMessage(getString(R.string.account_exporting), null, null);
        final ApiClient client = api();
        Exports.download(requireContext(), client, path, null, new Exports.Callback() {
            @Override
            public void onSaved(java.io.File file) {
                if (!isAlive()) {
                    return;
                }
                if (!Exports.open(requireContext(), file)) {
                    toast(getString(R.string.label_export_open_failed, file.getAbsolutePath()));
                } else {
                    toast(getString(R.string.account_export_done));
                }
            }

            @Override
            public void onError(ApiException error) {
                if (!isAlive()) {
                    return;
                }
                if (handleAuthFailure(error)) {
                    return;
                }
                showError(error, null);
            }
        });
    }

    // ------------------------------------------------------------------ 关于 / 服务器

    private void showAboutDialog() {
        String rawExpire = session.expiresAtRaw();
        String expire = rawExpire == null || rawExpire.trim().isEmpty()
                ? getString(R.string.account_token_never) : Format.dateTime(rawExpire);
        User user = session.user();
        String username = user == null || user.username == null ? session.lastUsername() : user.username;
        String role = user == null ? getString(R.string.account_role_unknown) : user.roleLabel();
        String message = getString(R.string.account_about_message,
                BuildConfig.VERSION_NAME, session.serverUrl(), username, role, expire);
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.account_about_title)
                .setMessage(message)
                .setPositiveButton(R.string.action_ok, null)
                .show();
    }

    private void showServerDialog() {
        final DialogServerBinding dialogBinding = DialogServerBinding.inflate(getLayoutInflater());
        dialogBinding.etServer.setText(session.serverUrl());
        if (dialogBinding.etServer.getText() != null) {
            dialogBinding.etServer.setSelection(dialogBinding.etServer.getText().length());
        }
        new MaterialAlertDialogBuilder(requireContext())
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
                    session.clearAuth();
                    toast(getString(R.string.server_changed_relogin));
                    openLoginClearTask();
                })
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    // ------------------------------------------------------------------ 退出登录

    private void confirmLogout() {
        if (loggingOut) {
            return;
        }
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.logout_title)
                .setMessage(R.string.logout_message)
                .setPositiveButton(R.string.action_logout, (dialog, which) -> logout())
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    private void logout() {
        if (loggingOut) {
            return;
        }
        loggingOut = true;
        binding.btnLogout.setEnabled(false);
        final ApiClient client = api();
        Tasks.run(() -> {
            try {
                client.logout();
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
        openLoginClearTask();
    }

    private void openLoginClearTask() {
        if (getActivity() == null) {
            return;
        }
        Intent intent = new Intent(requireContext(), LoginActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(intent);
        getActivity().finish();
    }

    private static String textOf(EditText editText) {
        return editText.getText() == null ? "" : editText.getText().toString().trim();
    }

    private static final class State {
        final User user;
        final int low;

        State(User user, int low) {
            this.user = user;
            this.low = low;
        }
    }

    private static final class SyncData {
        final List<Category> categories;
        final List<Component> components;

        SyncData(List<Category> categories, List<Component> components) {
            this.categories = categories == null ? new ArrayList<>() : categories;
            this.components = components == null ? new ArrayList<>() : components;
        }
    }
}
