package org.fbl.ecims;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.FragmentTransaction;

import org.fbl.ecims.data.AppSettings;
import org.fbl.ecims.databinding.ActivityMainBinding;
import org.fbl.ecims.ui.AccountFragment;
import org.fbl.ecims.ui.AssistantView;
import org.fbl.ecims.ui.BaseFragment;
import org.fbl.ecims.ui.CategoryFragment;
import org.fbl.ecims.ui.DataFragment;
import org.fbl.ecims.ui.HomeFragment;
import org.fbl.ecims.ui.TabBar;

/**
 * 主界面：底部四标签（品类 / 元件 / 数据 / 账户）。
 * 横屏平板在右侧常驻元件助手（layout-sw720dp-land 中多出一个 AssistantView）。
 */
public class MainActivity extends BaseActivity {

    public static final String EXTRA_TAB = "extra_tab";
    public static final String EXTRA_SEARCH = "extra_search";
    private static final String STATE_TAB = "state_tab";

    private static final String TAG_HOME = "home";
    private static final String TAG_CATEGORY = "category";
    private static final String TAG_DATA = "data";
    private static final String TAG_ACCOUNT = "account";

    private ActivityMainBinding binding;
    private AssistantView assistantView;
    private HomeFragment homeFragment;
    private CategoryFragment categoryFragment;
    private DataFragment dataFragment;
    private AccountFragment accountFragment;
    private String currentTab;

    public static Intent intentForTab(Context context, String tab) {
        Intent intent = new Intent(context, MainActivity.class);
        intent.putExtra(EXTRA_TAB, normalizeTab(tab));
        return intent;
    }

    public static Intent searchIntent(Context context, String keyword) {
        Intent intent = new Intent(context, MainActivity.class);
        intent.putExtra(EXTRA_SEARCH, keyword);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return intent;
    }

    private static String normalizeTab(@Nullable String tab) {
        if (TabBar.CATEGORY.equals(tab) || TabBar.DATA.equals(tab)
                || TabBar.ACCOUNT.equals(tab)) {
            return tab;
        }
        return TabBar.HOME;
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!session.isLoggedIn()) {
            goToLogin();
            return;
        }
        binding = ActivityMainBinding.inflate(getLayoutInflater());
        enableEdgeToEdge();
        setContentView(binding.getRoot());
        // 手机上键盘只遮住底部列表（搜索框在顶部），无需把底栏一起顶起；
        // 横屏平板的助手输入条在底部，需要跟随输入法让出空间。
        applyInsets(binding.getRoot(), getResources().getBoolean(R.bool.wide_screen));

        assistantView = findViewById(R.id.assistantView);
        if (assistantView != null) {
            assistantView.setCloseVisible(false);
        }

        setupTabs();

        String requested = savedInstanceState == null
                ? null : savedInstanceState.getString(STATE_TAB);
        if (requested == null) {
            requested = getIntent().getStringExtra(EXTRA_TAB);
        }
        if (requested == null) {
            requested = getDefaultTab();
        }
        selectTab(normalizeTab(requested));
        String initialSearch = getIntent().getStringExtra(EXTRA_SEARCH);
        if (initialSearch != null && !initialSearch.trim().isEmpty()) {
            openHomeWithSearch(initialSearch);
        }
        getIntent().removeExtra(EXTRA_TAB);
        getIntent().removeExtra(EXTRA_SEARCH);

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (TabBar.HOME.equals(currentTab) && homeFragment != null
                        && homeFragment.consumeBack()) {
                    return;
                }
                if (!TabBar.HOME.equals(currentTab)) {
                    selectTab(TabBar.HOME);
                    return;
                }
                finish();
            }
        });
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        if (currentTab != null) {
            outState.putString(STATE_TAB, currentTab);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent == null) {
            return;
        }
        String tab = intent.getStringExtra(EXTRA_TAB);
        if (tab != null) {
            selectTab(normalizeTab(tab));
        }
        String search = intent.getStringExtra(EXTRA_SEARCH);
        if (search != null && !search.trim().isEmpty()) {
            openHomeWithSearch(search);
        }
        intent.removeExtra(EXTRA_TAB);
        intent.removeExtra(EXTRA_SEARCH);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (assistantView != null) {
            assistantView.onHostResume();
        }
    }

    private String getDefaultTab() {
        if (getResources().getBoolean(R.bool.wide_screen)) {
            return TabBar.HOME;
        }
        return normalizeTab(AppSettings.defaultHome(this));
    }

    private void setupTabs() {
        int[] itemIds = {R.id.tabCategory, R.id.tabComponents, R.id.tabData, R.id.tabAccount};
        String[] tabs = {TabBar.CATEGORY, TabBar.HOME, TabBar.DATA, TabBar.ACCOUNT};
        for (int index = 0; index < itemIds.length; index++) {
            final String tab = tabs[index];
            View item = findViewById(itemIds[index]);
            if (item != null) {
                item.setOnClickListener(view -> selectTab(tab));
            }
        }
    }

    /** 从品类页或外部跳转时使用。 */
    public void selectTab(String tab) {
        String normalized = normalizeTab(tab);
        if (normalized.equals(currentTab)) {
            Fragment existing = findFragment(normalized);
            if (existing instanceof BaseFragment) {
                ((BaseFragment) existing).onShown();
            }
            return;
        }
        if (TabBar.HOME.equals(currentTab) && homeFragment != null) {
            homeFragment.clearSelectionIfNeeded();
        }

        FragmentManager manager = getSupportFragmentManager();
        Fragment target = ensureFragment(normalized);
        if (target == null) {
            return;
        }
        FragmentTransaction transaction = manager.beginTransaction();
        for (String tag : new String[]{TAG_HOME, TAG_CATEGORY, TAG_DATA, TAG_ACCOUNT}) {
            Fragment existing = manager.findFragmentByTag(tag);
            if (existing != null && existing != target) {
                transaction.hide(existing);
            }
        }
        if (target.isAdded()) {
            transaction.show(target);
        } else {
            transaction.add(R.id.content, target, normalized);
        }
        transaction.commitNow();

        currentTab = normalized;
        TabBar.render(binding.getRoot(), normalized);
        if (target instanceof BaseFragment) {
            ((BaseFragment) target).onShown();
        }
    }

    @Nullable
    private Fragment findFragment(String tab) {
        return getSupportFragmentManager().findFragmentByTag(tab);
    }

    private Fragment ensureFragment(String tab) {
        Fragment existing = findFragment(tab);
        if (existing != null) {
            rememberFragment(tab, existing);
            return existing;
        }
        if (TAG_HOME.equals(tab)) {
            homeFragment = new HomeFragment();
            return homeFragment;
        }
        if (TAG_CATEGORY.equals(tab)) {
            categoryFragment = new CategoryFragment();
            return categoryFragment;
        }
        if (TAG_DATA.equals(tab)) {
            dataFragment = new DataFragment();
            return dataFragment;
        }
        if (TAG_ACCOUNT.equals(tab)) {
            accountFragment = new AccountFragment();
            return accountFragment;
        }
        return null;
    }

    private void rememberFragment(String tab, Fragment fragment) {
        if (TAG_HOME.equals(tab) && fragment instanceof HomeFragment) {
            homeFragment = (HomeFragment) fragment;
        } else if (TAG_CATEGORY.equals(tab) && fragment instanceof CategoryFragment) {
            categoryFragment = (CategoryFragment) fragment;
        } else if (TAG_DATA.equals(tab) && fragment instanceof DataFragment) {
            dataFragment = (DataFragment) fragment;
        } else if (TAG_ACCOUNT.equals(tab) && fragment instanceof AccountFragment) {
            accountFragment = (AccountFragment) fragment;
        }
    }

    /** 品类卡片点击：切到元件表并应用品类筛选。 */
    public void openHomeWithCategory(long categoryId, @Nullable String name) {
        Fragment fragment = ensureFragment(TAG_HOME);
        if (fragment instanceof HomeFragment) {
            homeFragment = (HomeFragment) fragment;
            homeFragment.setCategoryFilter(categoryId, name);
        }
        selectTab(TabBar.HOME);
    }

    /** 首页助手胶囊：手机打开对话页；平板聚焦右侧常驻助手。 */
    public void openAssistant() {
        if (assistantView != null) {
            assistantView.focusInput();
            return;
        }
        startActivity(new Intent(this, ChatActivity.class));
    }

    /** 账户页点击「库存提醒」：切到元件表并只看低库存。 */
    public void openHomeLowStock() {
        Fragment fragment = ensureFragment(TAG_HOME);
        if (fragment instanceof HomeFragment) {
            homeFragment = (HomeFragment) fragment;
            homeFragment.setLowStockFilter();
        }
        selectTab(TabBar.HOME);
    }

    /** 扫码页识别到非 UID 内容：切到元件表并按关键字搜索。 */
    public void openHomeWithSearch(String keyword) {
        Fragment fragment = ensureFragment(TAG_HOME);
        if (fragment instanceof HomeFragment) {
            homeFragment = (HomeFragment) fragment;
            homeFragment.setSearchKeyword(keyword);
        }
        selectTab(TabBar.HOME);
    }

    /** 品类管理关闭后刷新首页品类胶囊。 */
    public void refreshHomeCategories() {
        if (homeFragment != null) {
            homeFragment.refreshCategories();
        }
    }
}
