package org.fbl.ecims;

import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.content.ContextCompat;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.slider.Slider;

import org.fbl.ecims.data.AppSettings;
import org.fbl.ecims.databinding.ActivitySettingsBinding;
import org.fbl.ecims.ui.TabBar;

/** 设置：主题 / 强调色 / 字体大小 / 列表密度 / 默认首页 / 库存提醒等。 */
public class SettingsActivity extends BaseActivity {

    private ActivitySettingsBinding binding;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!session.isLoggedIn()) {
            goToLogin();
            return;
        }
        binding = ActivitySettingsBinding.inflate(getLayoutInflater());
        enableEdgeToEdge();
        setContentView(binding.getRoot());
        applyInsets(binding.getRoot(), false);
        TabBar.bindExternal(this, binding.getRoot(), TabBar.ACCOUNT);

        binding.btnBack.setOnClickListener(view -> finish());
        setupTheme();
        setupAccent();
        setupFont();
        setupRows();
        updateValues();
    }

    private void updateValues() {
        binding.tvDensity.setText(AppSettings.compact(this)
                ? R.string.settings_density_compact : R.string.settings_density_standard);
        updateDefaultHomeText();
        updateFontLabel(Math.round(binding.sliderFont.getValue()));
    }

    // ------------------------------------------------------------------ 外观

    private void setupTheme() {
        binding.segLight.setOnClickListener(view -> selectTheme(AppSettings.THEME_LIGHT));
        binding.segDark.setOnClickListener(view -> selectTheme(AppSettings.THEME_DARK));
        binding.segAuto.setOnClickListener(view -> selectTheme(AppSettings.THEME_AUTO));
        updateThemeSegments();
    }

    private void updateThemeSegments() {
        String mode = AppSettings.themeMode(this);
        binding.segLight.setSelected(AppSettings.THEME_LIGHT.equals(mode));
        binding.segDark.setSelected(AppSettings.THEME_DARK.equals(mode));
        binding.segAuto.setSelected(AppSettings.THEME_AUTO.equals(mode));
    }

    private void selectTheme(String mode) {
        if (mode.equals(AppSettings.themeMode(this))) {
            return;
        }
        AppSettings.setThemeMode(this, mode);
        updateThemeSegments();
        toast(getString(R.string.settings_theme_applied));
        // 夜间模式由 AppCompatDelegate 统一应用到所有 Activity
        AppCompatDelegate.setDefaultNightMode(AppSettings.nightMode(this));
    }

    private void setupAccent() {
        binding.dotsAccent.removeAllViews();
        final String[] keys = {
                AppSettings.ACCENT_CINNABAR, AppSettings.ACCENT_INK,
                AppSettings.ACCENT_GREEN, AppSettings.ACCENT_BROWN,
                AppSettings.ACCENT_NEON_PURPLE, AppSettings.ACCENT_NEON_PINK
        };
        final int[] colorRes = {
                R.color.dot_cinnabar, R.color.dot_ink,
                R.color.dot_green, R.color.dot_brown,
                R.color.dot_neon_purple, R.color.dot_neon_pink
        };
        final int[] labelRes = {
                R.string.settings_accent_cinnabar, R.string.settings_accent_ink,
                R.string.settings_accent_green, R.string.settings_accent_brown,
                R.string.settings_accent_neon_purple, R.string.settings_accent_neon_pink
        };
        String current = AppSettings.accent(this);
        int dotSize = dp(16);
        int outerSize = dp(20);
        for (int index = 0; index < keys.length; index++) {
            final String key = keys[index];
            FrameLayout outer = new FrameLayout(this);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(outerSize, outerSize);
            if (index > 0) {
                params.leftMargin = dp(8);
            }
            outer.setLayoutParams(params);
            outer.setClickable(true);
            outer.setFocusable(true);
            outer.setContentDescription(getString(R.string.settings_accent_option_format,
                    getString(labelRes[index])));
            if (key.equals(current)) {
                outer.setBackgroundResource(R.drawable.bg_accent_ring);
            }
            View dot = new View(this);
            FrameLayout.LayoutParams dotParams = new FrameLayout.LayoutParams(dotSize, dotSize);
            dotParams.gravity = Gravity.CENTER;
            dot.setLayoutParams(dotParams);
            GradientDrawable shape = new GradientDrawable();
            shape.setShape(GradientDrawable.OVAL);
            shape.setColor(ContextCompat.getColor(this, colorRes[index]));
            dot.setBackground(shape);
            outer.addView(dot);
            outer.setOnClickListener(view -> selectAccent(key));
            binding.dotsAccent.addView(outer);
        }
    }

    private void selectAccent(String accent) {
        if (accent.equals(AppSettings.accent(this))) {
            return;
        }
        AppSettings.setAccent(this, accent);
        AppSettings.bumpUiRevision(this);
        toast(getString(R.string.settings_accent_applied));
        recreate();
    }

    private void setupFont() {
        int index = fontIndex(AppSettings.fontSize(this));
        binding.sliderFont.setValue(index);
        updateFontLabel(index);
        binding.sliderFont.addOnChangeListener((slider, value, fromUser) -> {
            if (fromUser) {
                updateFontLabel(Math.round(value));
            }
        });
        binding.sliderFont.addOnSliderTouchListener(new Slider.OnSliderTouchListener() {
            @Override
            public void onStartTrackingTouch(@androidx.annotation.NonNull Slider slider) {
            }

            @Override
            public void onStopTrackingTouch(@androidx.annotation.NonNull Slider slider) {
                String desired = fontKey(Math.round(slider.getValue()));
                if (desired.equals(AppSettings.fontSize(SettingsActivity.this))) {
                    return;
                }
                AppSettings.setFontSize(SettingsActivity.this, desired);
                AppSettings.bumpUiRevision(SettingsActivity.this);
                toast(getString(R.string.settings_font_applied));
                recreate();
            }
        });
    }

    private static int fontIndex(String value) {
        if (AppSettings.FONT_SMALL.equals(value)) {
            return 0;
        }
        if (AppSettings.FONT_LARGE.equals(value)) {
            return 2;
        }
        return 1;
    }

    private static String fontKey(int index) {
        if (index <= 0) {
            return AppSettings.FONT_SMALL;
        }
        if (index >= 2) {
            return AppSettings.FONT_LARGE;
        }
        return AppSettings.FONT_STANDARD;
    }

    private void updateFontLabel(int index) {
        if (binding == null) {
            return;
        }
        if (index <= 0) {
            binding.tvFont.setText(R.string.settings_font_small);
        } else if (index >= 2) {
            binding.tvFont.setText(R.string.settings_font_large);
        } else {
            binding.tvFont.setText(R.string.settings_font_standard);
        }
    }

    // ------------------------------------------------------------------ 显示 / 其他

    private void setupRows() {
        binding.rowDensity.setOnClickListener(view -> showDensityDialog());
        binding.rowUnits.setOnClickListener(view -> showInfoDialog(
                R.string.settings_units_title, R.string.settings_units_message));
        binding.rowDefaultHome.setOnClickListener(view -> showDefaultHomeDialog());
        binding.rowColumns.setOnClickListener(view -> showInfoDialog(
                R.string.settings_columns, R.string.settings_columns_message));
        binding.rowLanguage.setOnClickListener(view -> showInfoDialog(
                R.string.settings_language, R.string.settings_language_message));

        binding.swNotify.setChecked(AppSettings.notifyLowStock(this));
        binding.swNotify.setOnCheckedChangeListener((button, checked) -> {
            AppSettings.setNotifyLowStock(this, checked);
            toast(getString(checked ? R.string.settings_notify_on : R.string.settings_notify_off));
        });
    }

    private void showDensityDialog() {
        final String[] keys = {AppSettings.DENSITY_STANDARD, AppSettings.DENSITY_COMPACT};
        final String[] labels = {
                getString(R.string.settings_density_standard),
                getString(R.string.settings_density_compact)
        };
        int checked = AppSettings.compact(this) ? 1 : 0;
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.settings_density_title)
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    dialog.dismiss();
                    String desired = keys[which];
                    if (desired.equals(AppSettings.density(SettingsActivity.this))) {
                        return;
                    }
                    AppSettings.setDensity(SettingsActivity.this, desired);
                    AppSettings.bumpUiRevision(SettingsActivity.this);
                    toast(getString(R.string.settings_density_applied));
                    recreate();
                })
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    private void showDefaultHomeDialog() {
        final String[] keys = {
                AppSettings.HOME_COMPONENTS, AppSettings.HOME_CATEGORY, AppSettings.HOME_DATA
        };
        final String[] labels = {
                getString(R.string.settings_home_components),
                getString(R.string.settings_home_category),
                getString(R.string.settings_home_data)
        };
        int checked = 0;
        String current = AppSettings.defaultHome(this);
        for (int index = 0; index < keys.length; index++) {
            if (keys[index].equals(current)) {
                checked = index;
                break;
            }
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.settings_default_home)
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    dialog.dismiss();
                    if (keys[which].equals(AppSettings.defaultHome(SettingsActivity.this))) {
                        return;
                    }
                    AppSettings.setDefaultHome(SettingsActivity.this, keys[which]);
                    updateDefaultHomeText();
                    toast(getString(R.string.settings_default_home_applied));
                })
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    private void updateDefaultHomeText() {
        if (binding == null) {
            return;
        }
        String value = AppSettings.defaultHome(this);
        if (AppSettings.HOME_CATEGORY.equals(value)) {
            binding.tvDefaultHome.setText(R.string.settings_home_category);
        } else if (AppSettings.HOME_DATA.equals(value)) {
            binding.tvDefaultHome.setText(R.string.settings_home_data);
        } else {
            binding.tvDefaultHome.setText(R.string.settings_home_components);
        }
    }

    private void showInfoDialog(int titleRes, int messageRes) {
        new MaterialAlertDialogBuilder(this)
                .setTitle(titleRes)
                .setMessage(messageRes)
                .setPositiveButton(R.string.action_ok, null)
                .show();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
