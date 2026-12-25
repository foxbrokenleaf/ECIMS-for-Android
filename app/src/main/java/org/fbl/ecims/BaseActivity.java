package org.fbl.ecims;

import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.google.android.material.snackbar.Snackbar;

import org.fbl.ecims.api.ApiClient;
import org.fbl.ecims.api.ApiException;
import org.fbl.ecims.data.AppSettings;
import org.fbl.ecims.data.Session;

/** 所有界面的公共逻辑：会话、主题、API 客户端、401 处理、Snackbar、系统栏内边距。 */
public abstract class BaseActivity extends AppCompatActivity {

    protected Session session;
    private int appliedUiRevision;

    @Override
    protected void attachBaseContext(Context newBase) {
        // 自定义字号：让所有 sp 文本随设置缩放
        super.attachBaseContext(AppSettings.wrapBaseContext(newBase));
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        // 强调色通过主题覆盖生效，必须在 super.onCreate 之前设置
        setTheme(AppSettings.themeRes(this));
        super.onCreate(savedInstanceState);
        session = Session.get(this);
        appliedUiRevision = AppSettings.uiRevision(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 设置页改变了强调色/字号/密度：旧页面恢复时自动重建，避免主题不一致
        int revision = AppSettings.uiRevision(this);
        if (revision != appliedUiRevision) {
            appliedUiRevision = revision;
            if (!isFinishing() && !isDestroyed()) {
                recreate();
            }
        }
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
        // 有些设备/窗口在 setContentView 之前已经分发过一次 insets；
        // 主动请求一次，确保监听器一定会收到当前系统栏尺寸。
        ViewCompat.requestApplyInsets(root);
    }

    protected void enableEdgeToEdge() {
        EdgeToEdge.enable(this);
        applySystemBarIcons(prefersLightSystemBarIcons());
    }

    /**
     * 页面背景本身是深色（例如扫码页）时返回 true，强制使用浅色系统栏图标。
     * 其他页面按当前深浅模式自动选择。
     */
    protected boolean prefersLightSystemBarIcons() {
        return false;
    }

    protected void applySystemBarIcons(boolean lightIcons) {
        boolean darkBackground = lightIcons || isNightMode();
        boolean light = darkBackground;
        WindowInsetsControllerCompat controller =
                new WindowInsetsControllerCompat(getWindow(), getWindow().getDecorView());
        controller.setAppearanceLightStatusBars(!light);
        controller.setAppearanceLightNavigationBars(!light);
    }

    protected boolean isNightMode() {
        return (getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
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
