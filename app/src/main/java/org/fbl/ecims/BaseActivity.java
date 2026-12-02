package org.fbl.ecims;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.snackbar.Snackbar;

import org.fbl.ecims.api.ApiClient;
import org.fbl.ecims.api.ApiException;
import org.fbl.ecims.data.Session;

/** 所有界面的公共逻辑：会话、API 客户端、401 处理、Snackbar、系统栏内边距。 */
public abstract class BaseActivity extends AppCompatActivity {

    protected Session session;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        session = Session.get(this);
    }

    protected ApiClient api() {
        return new ApiClient(session.serverUrl(), session.token());
    }

    protected boolean isAlive() {
        return !isFinishing() && !isDestroyed();
    }

    /** 根布局避开状态栏/导航栏；登录页等需要避让输入法时传 {@code true}。 */
    protected void applyInsets(View root, final boolean includeIme) {
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            int types = WindowInsetsCompat.Type.systemBars();
            if (includeIme) {
                types |= WindowInsetsCompat.Type.ime();
            }
            Insets bars = insets.getInsets(types);
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
    }

    protected void enableEdgeToEdge() {
        EdgeToEdge.enable(this);
    }

    protected void goToLogin() {
        Intent intent = new Intent(this, LoginActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(intent);
        finish();
    }

    /**
     * token 失效时统一清理并回登录页。
     *
     * @return {@code true} 表示已经处理（调用方不要再提示网络错误）
     */
    protected boolean handleAuthFailure(ApiException error) {
        if (error == null || !error.isUnauthorized()) {
            return false;
        }
        session.clearAuth();
        Toast.makeText(this, R.string.session_expired, Toast.LENGTH_LONG).show();
        goToLogin();
        return true;
    }

    protected void showError(ApiException error, @Nullable Runnable retry) {
        if (error == null || handleAuthFailure(error)) {
            return;
        }
        String action = retry == null ? null : getString(R.string.action_retry);
        showMessage(error.userMessage(), action, retry);
    }

    protected void showMessage(String message, @Nullable String actionText, @Nullable Runnable action) {
        View anchor = findViewById(android.R.id.content);
        if (anchor == null || !isAlive()) {
            return;
        }
        Snackbar bar = Snackbar.make(anchor, message, Snackbar.LENGTH_LONG);
        if (actionText != null && action != null) {
            bar.setAction(actionText, view -> action.run());
        }
        bar.show();
    }

    protected void toast(String message) {
        if (!isAlive()) {
            return;
        }
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }
}
