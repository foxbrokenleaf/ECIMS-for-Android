package org.fbl.ecims.ui;

import android.app.Activity;
import android.content.Intent;
import android.view.View;

import androidx.annotation.NonNull;

import org.fbl.ecims.MainActivity;
import org.fbl.ecims.R;

/**
 * 底部四标签（品类 / 元件 / 数据 / 账户）。
 * 首页/品类/数据/账户由 MainActivity 内部切换；详情、设置等独立 Activity
 * 复用同一个 include，点击时回到 MainActivity 对应标签。
 */
public final class TabBar {

    public static final String CATEGORY = "category";
    public static final String HOME = "home";
    public static final String DATA = "data";
    public static final String ACCOUNT = "account";

    private TabBar() {
    }

    private static final int[][] TABS = {
            {R.id.tabCategory, R.id.ivTabCategory, R.id.tvTabCategory},
            {R.id.tabComponents, R.id.ivTabComponents, R.id.tvTabComponents},
            {R.id.tabData, R.id.ivTabData, R.id.tvTabData},
            {R.id.tabAccount, R.id.ivTabAccount, R.id.tvTabAccount},
    };

    private static final String[] VALUES = {CATEGORY, HOME, DATA, ACCOUNT};

    /** 只更新选中外观（MainActivity 内部切页时用）。 */
    public static void render(@NonNull View root, String selected) {
        for (int index = 0; index < TABS.length; index++) {
            View item = root.findViewById(TABS[index][0]);
            if (item == null) {
                continue;
            }
            boolean on = VALUES[index].equals(selected);
            setSelectedRecursive(item, on);
            View label = root.findViewById(TABS[index][2]);
            if (label instanceof android.widget.TextView
                    && item.getContentDescription() == null) {
                item.setContentDescription(((android.widget.TextView) label).getText());
            }
        }
    }

    /** 详情/设置等独立页：点击标签回到 MainActivity 对应标签并结束当前页。 */
    public static void bindExternal(@NonNull final Activity activity,
                                    @NonNull View root,
                                    String selected) {
        render(root, selected);
        for (int index = 0; index < TABS.length; index++) {
            final String tab = VALUES[index];
            View item = root.findViewById(TABS[index][0]);
            if (item == null) {
                continue;
            }
            item.setOnClickListener(view -> {
                Intent intent = MainActivity.intentForTab(activity, tab);
                intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                activity.startActivity(intent);
                activity.finish();
            });
        }
    }

    private static void setSelectedRecursive(View view, boolean selected) {
        view.setSelected(selected);
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) {
                setSelectedRecursive(group.getChildAt(index), selected);
            }
        }
    }
}
