package org.fbl.ecims;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;

import org.fbl.ecims.api.ApiClient;
import org.fbl.ecims.api.ApiException;
import org.fbl.ecims.databinding.ActivityLoginBinding;
import org.fbl.ecims.model.LoginResult;
import org.fbl.ecims.util.ServerUrls;
import org.fbl.ecims.util.Tasks;

/** 登录页：服务器地址 + 用户名 + 密码 → POST /api/v1/auth/login/。 */
public class LoginActivity extends BaseActivity {

    private ActivityLoginBinding binding;
    private boolean busy;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (session.isLoggedIn()) {
            openMain();
            return;
        }
        binding = ActivityLoginBinding.inflate(getLayoutInflater());
        enableEdgeToEdge();
        setContentView(binding.getRoot());
        applyInsets(binding.getRoot(), true);

        binding.btnLogin.setOnClickListener(view -> submit());
        binding.etPassword.setOnEditorActionListener((view, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE || actionId == EditorInfo.IME_ACTION_GO) {
                submit();
                return true;
            }
            return false;
        });
        prepareForm();
    }

    private void prepareForm() {
        binding.etServer.setText(session.serverUrl());
        binding.etUsername.setText(session.lastUsername());
        if (!session.hasToken() && session.expiresAtMillis() > 0) {
            showErrorText(getString(R.string.session_expired));
        }
        if (!text(binding.etUsername).isEmpty()) {
            binding.etPassword.requestFocus();
        }
    }

    private void submit() {
        if (busy) {
            return;
        }
        hideKeyboard();
        binding.tilServer.setError(null);
        binding.tilUsername.setError(null);
        binding.tilPassword.setError(null);
        hideErrorText();

        final String server = ServerUrls.normalize(text(binding.etServer));
        if (server == null) {
            binding.tilServer.setError(getString(R.string.error_server_invalid));
            return;
        }
        final String username = text(binding.etUsername);
        if (username.isEmpty()) {
            binding.tilUsername.setError(getString(R.string.error_username_required));
            return;
        }
        final String password = text(binding.etPassword);
        if (password.isEmpty()) {
            binding.tilPassword.setError(getString(R.string.error_password_required));
            return;
        }
        setBusy(true);
        final ApiClient client = new ApiClient(server, null);
        Tasks.run(() -> client.login(username, password), new Tasks.Callback<LoginResult>() {
            @Override
            public void onSuccess(LoginResult result) {
                if (!isAlive()) {
                    return;
                }
                if (result == null || result.token == null || result.token.isEmpty()) {
                    setBusy(false);
                    showErrorText(getString(R.string.error_generic));
                    return;
                }
                session.setServerUrl(server);
                session.saveLogin(result, username);
                setBusy(false);
                openMain();
            }

            @Override
            public void onError(ApiException error) {
                if (!isAlive()) {
                    return;
                }
                setBusy(false);
                String fieldError = error.firstFieldError("username");
                if (fieldError != null) {
                    binding.tilUsername.setError(fieldError);
                }
                String passwordError = error.firstFieldError("password");
                if (passwordError != null) {
                    binding.tilPassword.setError(passwordError);
                }
                showErrorText(error.userMessage());
            }
        });
    }

    private void setBusy(boolean value) {
        busy = value;
        binding.btnLogin.setEnabled(!value);
        binding.btnLogin.setText(value ? R.string.login_busy : R.string.action_login);
        binding.progressBar.setVisibility(value ? View.VISIBLE : View.GONE);
        binding.etServer.setEnabled(!value);
        binding.etUsername.setEnabled(!value);
        binding.etPassword.setEnabled(!value);
    }

    private void showErrorText(String message) {
        binding.tvError.setText(message);
        binding.tvError.setVisibility(View.VISIBLE);
    }

    private void hideErrorText() {
        binding.tvError.setVisibility(View.GONE);
    }

    private void openMain() {
        startActivity(new Intent(this, MainActivity.class));
        finish();
    }

    private void hideKeyboard() {
        View focus = getCurrentFocus();
        if (focus == null) {
            return;
        }
        InputMethodManager manager =
                (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (manager != null) {
            manager.hideSoftInputFromWindow(focus.getWindowToken(), 0);
        }
    }

    private static String text(android.widget.EditText editText) {
        return editText.getText() == null ? "" : editText.getText().toString().trim();
    }
}
