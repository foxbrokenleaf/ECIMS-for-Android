package org.fbl.ecims;

import android.os.Bundle;
import android.view.View;
import android.widget.EditText;

import androidx.annotation.Nullable;

import org.fbl.ecims.api.ApiClient;
import org.fbl.ecims.api.ApiException;
import org.fbl.ecims.databinding.ActivityAiConfigBinding;
import org.fbl.ecims.model.AiConfig;
import org.fbl.ecims.model.AiConfigUpdate;
import org.fbl.ecims.util.Tasks;

/** 查看/修改当前用户的 AI 配置（GET/POST /api/v1/ai/config/）。 */
public class AIConfigActivity extends BaseActivity {

    private ActivityAiConfigBinding binding;
    private boolean loading;
    private boolean saving;
    private AiConfig loadedConfig;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!session.isLoggedIn()) {
            goToLogin();
            return;
        }
        binding = ActivityAiConfigBinding.inflate(getLayoutInflater());
        enableEdgeToEdge();
        setContentView(binding.getRoot());
        applyInsets(binding.getRoot(), true);

        binding.btnBack.setOnClickListener(view -> finish());
        binding.btnSave.setOnClickListener(view -> save());
        loadConfig();
    }

    // ------------------------------------------------------------------ 读取

    private void loadConfig() {
        if (loading) {
            return;
        }
        loading = true;
        setBusy(true);
        binding.btnSave.setText(R.string.ai_config_save);
        final ApiClient client = api();
        Tasks.run(() -> client.aiConfig(), new Tasks.Callback<AiConfig>() {
            @Override
            public void onSuccess(AiConfig value) {
                loading = false;
                if (!isAlive() || binding == null) {
                    return;
                }
                setBusy(false);
                loadedConfig = value == null ? new AiConfig() : value;
                populate(loadedConfig);
            }

            @Override
            public void onError(ApiException error) {
                loading = false;
                if (!isAlive() || binding == null) {
                    return;
                }
                setBusy(false);
                if (handleAuthFailure(error)) {
                    return;
                }
                binding.tvStatus.setText(R.string.ai_config_load_error);
                showError(error, AIConfigActivity.this::loadConfig);
            }
        });
    }

    private void populate(AiConfig config) {
        binding.etBaseUrl.setText(config.apiBaseUrl == null ? "" : config.apiBaseUrl);
        binding.etModel.setText(config.model == null ? "" : config.model);
        binding.etApiKey.setText("");
        binding.swActive.setChecked(config.active);
        binding.cbClearKey.setVisibility(config.hasKey ? View.VISIBLE : View.GONE);
        binding.cbClearKey.setChecked(false);
        String state = getString(config.hasKey
                ? R.string.ai_config_has_key : R.string.ai_config_no_key);
        if (config.hasKey) {
            binding.tilApiKey.setHelperText(getString(R.string.ai_config_status_format,
                    state, getString(R.string.ai_config_key_keep_hint)));
        } else {
            binding.tilApiKey.setHelperText(state);
        }
        binding.tvStatus.setText(config.configured
                ? R.string.ai_config_loaded_configured
                : R.string.ai_config_loaded_unconfigured);
    }

    // ------------------------------------------------------------------ 保存

    private void save() {
        if (saving || loading) {
            return;
        }
        clearErrors();
        String baseUrl = text(binding.etBaseUrl);
        String model = text(binding.etModel);
        String apiKey = text(binding.etApiKey);
        boolean active = binding.swActive.isChecked();

        boolean valid = true;
        if (!baseUrl.isEmpty()
                && !baseUrl.startsWith("http://") && !baseUrl.startsWith("https://")) {
            binding.tilBaseUrl.setError(getString(R.string.ai_config_http_required));
            valid = false;
        }
        if (active) {
            if (baseUrl.isEmpty()) {
                binding.tilBaseUrl.setError(getString(R.string.ai_config_required));
                valid = false;
            }
            if (model.isEmpty()) {
                binding.tilModel.setError(getString(R.string.ai_config_model_required));
                valid = false;
            }
        }
        if (!valid) {
            return;
        }

        final AiConfigUpdate update = AiConfigUpdate.from(
                loadedConfig == null ? new AiConfig() : loadedConfig);
        update.apiBaseUrl = baseUrl;
        update.model = model;
        update.active = active;
        update.apiKey = apiKey;
        update.clearKey = apiKey.isEmpty() && binding.cbClearKey.isChecked();

        saving = true;
        setBusy(true);
        binding.btnSave.setText(R.string.ai_config_saving);
        final ApiClient client = api();
        Tasks.run(() -> client.saveAiConfig(update), new Tasks.Callback<AiConfig>() {
            @Override
            public void onSuccess(AiConfig value) {
                saving = false;
                if (!isAlive() || binding == null) {
                    return;
                }
                setBusy(false);
                loadedConfig = value == null ? loadedConfig : value;
                toast(getString(R.string.ai_config_saved));
                setResult(RESULT_OK);
                finish();
            }

            @Override
            public void onError(ApiException error) {
                saving = false;
                if (!isAlive() || binding == null) {
                    return;
                }
                setBusy(false);
                binding.btnSave.setText(R.string.ai_config_save);
                if (handleAuthFailure(error)) {
                    return;
                }
                if (error != null) {
                    String field = error.firstFieldError("api_base_url");
                    if (field != null) {
                        binding.tilBaseUrl.setError(field);
                    }
                    field = error.firstFieldError("model");
                    if (field != null) {
                        binding.tilModel.setError(field);
                    }
                    field = error.firstFieldError("api_key");
                    if (field != null) {
                        binding.tilApiKey.setError(field);
                    }
                }
                showError(error, null);
            }
        });
    }

    private void setBusy(boolean busy) {
        binding.progressBar.setVisibility(busy ? View.VISIBLE : View.GONE);
        binding.btnSave.setEnabled(!busy);
        binding.btnSave.setAlpha(busy ? 0.5f : 1f);
        binding.etBaseUrl.setEnabled(!busy);
        binding.etModel.setEnabled(!busy);
        binding.etApiKey.setEnabled(!busy);
        binding.swActive.setEnabled(!busy);
        binding.cbClearKey.setEnabled(!busy);
        binding.tilBaseUrl.setEnabled(!busy);
        binding.tilModel.setEnabled(!busy);
        binding.tilApiKey.setEnabled(!busy);
    }

    private void clearErrors() {
        binding.tilBaseUrl.setError(null);
        binding.tilModel.setError(null);
        binding.tilApiKey.setError(null);
    }

    private static String text(EditText editText) {
        return editText.getText() == null ? "" : editText.getText().toString().trim();
    }
}
