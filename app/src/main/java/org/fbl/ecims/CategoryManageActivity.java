package org.fbl.ecims;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.fbl.ecims.api.ApiException;
import org.fbl.ecims.databinding.ActivityCategoryManageBinding;
import org.fbl.ecims.databinding.DialogCategoryBulkBinding;
import org.fbl.ecims.databinding.DialogCategoryEditBinding;
import org.fbl.ecims.databinding.ItemCategoryManageBinding;
import org.fbl.ecims.model.BulkCategoryResult;
import org.fbl.ecims.model.Category;
import org.fbl.ecims.model.CategoryDraft;
import org.fbl.ecims.util.Format;
import org.fbl.ecims.util.Tasks;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 品类维护：展示全部启用中的品类（按 full_path 排序），点击条目编辑，
 * 右上角新增仅超级用户可见。保存成功后会重新拉取列表并提示。
 */
public class CategoryManageActivity extends BaseActivity {

    private final List<Category> categories = new ArrayList<>();
    private final Map<Long, Category> categoryIndex = new HashMap<>();

    private ActivityCategoryManageBinding binding;
    private CategoryAdapter adapter;
    private boolean loading;
    private boolean pendingReload;
    private boolean canCreate;

    public static Intent intent(Context context) {
        return new Intent(context, CategoryManageActivity.class);
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!session.isLoggedIn()) {
            goToLogin();
            return;
        }

        binding = ActivityCategoryManageBinding.inflate(getLayoutInflater());
        enableEdgeToEdge();
        setContentView(binding.getRoot());
        applyInsets(binding.getRoot(), false);

        canCreate = isSuperuser();

        binding.toolbar.setNavigationOnClickListener(view -> finish());
        binding.toolbar.inflateMenu(R.menu.menu_category_manage);
        MenuItem addItem = binding.toolbar.getMenu().findItem(R.id.action_add_category);
        if (addItem != null) {
            addItem.setVisible(canCreate);
        }
        MenuItem bulkItem = binding.toolbar.getMenu().findItem(R.id.action_bulk_add_category);
        if (bulkItem != null) {
            bulkItem.setVisible(canCreate);
        }
        binding.toolbar.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.action_add_category) {
                if (!canCreate) {
                    toast(getString(R.string.maint_superuser_only_category));
                    return true;
                }
                showEditor(null);
                return true;
            }
            if (item.getItemId() == R.id.action_bulk_add_category) {
                if (!canCreate) {
                    toast(getString(R.string.maint_superuser_only_category));
                    return true;
                }
                showBulkCreate();
                return true;
            }
            return false;
        });

        adapter = new CategoryAdapter(this::showEditor);
        binding.recyclerView.setLayoutManager(new LinearLayoutManager(this));
        binding.recyclerView.setAdapter(adapter);

        binding.swipeRefresh.setOnRefreshListener(this::loadCategories);
        binding.btnRetry.setOnClickListener(view -> loadCategories());

        loadCategories();
    }

    private boolean isSuperuser() {
        return session.user() != null && session.user().superuser;
    }

    // ------------------------------------------------------------------ 列表

    private void loadCategories() {
        if (loading) {
            pendingReload = true;
            return;
        }
        loading = true;
        binding.swipeRefresh.setRefreshing(true);
        Tasks.run(() -> api().categories(null), new Tasks.Callback<List<Category>>() {
            @Override
            public void onSuccess(List<Category> value) {
                if (!isAlive()) {
                    return;
                }
                loading = false;
                binding.swipeRefresh.setRefreshing(false);
                categories.clear();
                categoryIndex.clear();
                if (value != null) {
                    categories.addAll(Category.sorted(value));
                }
                for (Category category : categories) {
                    categoryIndex.put(category.id, category);
                }
                adapter.submit(categories);
                updateEmptyState(null);
                afterLoadFinished();
            }

            @Override
            public void onError(ApiException error) {
                if (!isAlive()) {
                    return;
                }
                loading = false;
                binding.swipeRefresh.setRefreshing(false);
                if (handleAuthFailure(error)) {
                    return;
                }
                updateEmptyState(error);
                showError(error, CategoryManageActivity.this::loadCategories);
                afterLoadFinished();
            }
        });
    }

    /** 保存/停用成功时如果正好在刷新，等本次请求结束后再拉一次，保证列表最新。 */
    private void afterLoadFinished() {
        if (pendingReload) {
            pendingReload = false;
            loadCategories();
        }
    }

    private void updateEmptyState(@Nullable ApiException error) {
        boolean empty = adapter.getItemCount() == 0;
        binding.emptyView.setVisibility(empty ? View.VISIBLE : View.GONE);
        if (!empty) {
            return;
        }
        if (error != null) {
            binding.tvEmptyTitle.setText(R.string.empty_error_title);
            binding.tvEmptyHint.setText(error.userMessage());
            binding.btnRetry.setVisibility(View.VISIBLE);
        } else {
            binding.tvEmptyTitle.setText(R.string.maint_empty_title);
            binding.tvEmptyHint.setText(R.string.maint_empty_hint);
            binding.btnRetry.setVisibility(View.GONE);
        }
    }

    // ------------------------------------------------------------------ 新增 / 编辑

    private void showEditor(@Nullable final Category editingCategory) {
        final DialogCategoryEditBinding dialogBinding =
                DialogCategoryEditBinding.inflate(getLayoutInflater());
        final boolean editing = editingCategory != null;
        final Long[] parentId = {editing ? editingCategory.parentId : null};

        dialogBinding.etCode.setEnabled(false);
        if (editing) {
            dialogBinding.etName.setText(editingCategory.name == null ? "" : editingCategory.name);
            dialogBinding.etCode.setText(editingCategory.code == null ? "" : editingCategory.code);
        } else {
            // 编码由服务端自动生成，新增时不需要展示
            dialogBinding.tilCode.setVisibility(View.GONE);
        }
        updateParentButton(dialogBinding, parentId[0]);
        dialogBinding.btnParent.setOnClickListener(view ->
                showParentPicker(dialogBinding, editingCategory, parentId));

        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this)
                .setTitle(editing
                        ? R.string.maint_category_edit_title
                        : R.string.maint_category_create_title)
                .setView(dialogBinding.getRoot())
                .setPositiveButton(R.string.maint_save, null)
                .setNegativeButton(R.string.action_cancel, null);
        if (editing) {
            builder.setNeutralButton(R.string.maint_action_disable, null);
        }

        final AlertDialog dialog = builder.create();
        dialog.setOnShowListener(ignored -> {
            Button positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            if (positive != null) {
                positive.setOnClickListener(view ->
                        saveCategory(dialog, dialogBinding, editingCategory, parentId[0]));
            }
            Button neutral = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
            if (neutral != null) {
                neutral.setTextColor(ContextCompat.getColor(this, R.color.stock_out));
                neutral.setOnClickListener(view -> confirmDisable(dialog, editingCategory));
            }
        });
        dialog.show();
    }

    private void updateParentButton(DialogCategoryEditBinding dialogBinding, @Nullable Long parentId) {
        if (parentId == null) {
            dialogBinding.btnParent.setText(getString(R.string.maint_category_parent_selected,
                    getString(R.string.maint_category_parent_none)));
            return;
        }
        Category parent = categoryIndex.get(parentId);
        String label = parent == null
                ? getString(R.string.maint_category_parent_id_format, parentId)
                : parent.fullPathOrName();
        dialogBinding.btnParent.setText(getString(R.string.maint_category_parent_selected, label));
    }

    private void showParentPicker(DialogCategoryEditBinding dialogBinding,
                                  @Nullable Category editingCategory,
                                  final Long[] parentId) {
        final List<Category> candidates = parentCandidates(editingCategory);
        final List<String> labels = new ArrayList<>();
        labels.add(getString(R.string.maint_category_parent_none));
        int checked = 0;
        for (int index = 0; index < candidates.size(); index++) {
            Category candidate = candidates.get(index);
            labels.add(candidate.fullPathOrName());
            if (parentId[0] != null && candidate.id == parentId[0]) {
                checked = index + 1;
            }
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.maint_category_parent_title)
                .setSingleChoiceItems(labels.toArray(new String[0]), checked, (dialog, which) -> {
                    parentId[0] = which == 0 ? null : candidates.get(which - 1).id;
                    updateParentButton(dialogBinding, parentId[0]);
                    dialog.dismiss();
                })
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    /** 上级候选：排除自身与自身子孙，避免后端返回 invalid_parent。 */
    private List<Category> parentCandidates(@Nullable Category editingCategory) {
        List<Category> candidates = new ArrayList<>();
        for (Category category : categories) {
            if (editingCategory != null && (category.id == editingCategory.id
                    || isDescendantOf(category, editingCategory.id))) {
                continue;
            }
            candidates.add(category);
        }
        return candidates;
    }

    private boolean isDescendantOf(Category category, long ancestorId) {
        Long parentId = category.parentId;
        int guard = 0;
        while (parentId != null && guard++ < 64) {
            if (parentId == ancestorId) {
                return true;
            }
            Category parent = categoryIndex.get(parentId);
            if (parent == null) {
                return false;
            }
            parentId = parent.parentId;
        }
        return false;
    }

    private void saveCategory(final AlertDialog dialog,
                              DialogCategoryEditBinding dialogBinding,
                              @Nullable final Category editingCategory,
                              @Nullable Long parentId) {
        CategoryDraft draft = new CategoryDraft();
        draft.name = textOf(dialogBinding.etName);
        draft.description = textOf(dialogBinding.etDescription);
        draft.parentId = parentId;

        String error = draft.validate();
        if (error != null) {
            showDialogError(dialogBinding, error);
            return;
        }
        hideDialogError(dialogBinding);
        setDialogBusy(dialog, true, R.string.maint_saving);

        final boolean editing = editingCategory != null;
        final CategoryDraft payload = draft;
        Tasks.run(() -> {
            if (editing) {
                return api().editCategory(editingCategory.id, payload);
            }
            return api().createCategory(payload);
        }, new Tasks.Callback<Category>() {
            @Override
            public void onSuccess(Category value) {
                if (!isAlive()) {
                    return;
                }
                if (dialog.isShowing()) {
                    dialog.dismiss();
                }
                showMessage(getString(R.string.maint_category_saved), null, null);
                loadCategories();
            }

            @Override
            public void onError(ApiException error) {
                if (!isAlive()) {
                    return;
                }
                if (handleAuthFailure(error)) {
                    if (dialog.isShowing()) {
                        dialog.dismiss();
                    }
                    return;
                }
                setDialogBusy(dialog, false, R.string.maint_saving);
                showError(error, null);
            }
        });
    }

    // ------------------------------------------------------------------ 批量新增

    private void showBulkCreate() {
        final DialogCategoryBulkBinding dialogBinding =
                DialogCategoryBulkBinding.inflate(getLayoutInflater());
        final Long[] parentId = {null};
        updateBulkParentButton(dialogBinding, parentId[0]);
        dialogBinding.btnParent.setOnClickListener(view ->
                showBulkParentPicker(dialogBinding, parentId));

        final AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.maint_bulk_category_title)
                .setView(dialogBinding.getRoot())
                .setPositiveButton(R.string.maint_action_add_category, null)
                .setNegativeButton(R.string.action_cancel, null)
                .create();
        dialog.setOnShowListener(ignored -> {
            Button positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            if (positive != null) {
                positive.setOnClickListener(view ->
                        submitBulk(dialog, dialogBinding, parentId[0]));
            }
        });
        dialog.show();
    }

    private void updateBulkParentButton(DialogCategoryBulkBinding dialogBinding,
                                        @Nullable Long parentId) {
        String label;
        if (parentId == null) {
            label = getString(R.string.maint_bulk_parent_none);
        } else {
            Category parent = categoryIndex.get(parentId);
            label = parent == null ? String.valueOf(parentId) : parent.fullPathOrName();
        }
        dialogBinding.btnParent.setText(getString(R.string.maint_bulk_parent_label, label));
    }

    private void showBulkParentPicker(DialogCategoryBulkBinding dialogBinding,
                                      final Long[] parentId) {
        final List<Category> candidates = parentCandidates(null);
        final List<String> labels = new ArrayList<>();
        labels.add(getString(R.string.maint_bulk_parent_none));
        int checked = 0;
        for (int index = 0; index < candidates.size(); index++) {
            Category candidate = candidates.get(index);
            labels.add(candidate.fullPathOrName());
            if (parentId[0] != null && candidate.id == parentId[0]) {
                checked = index + 1;
            }
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.maint_category_parent_title)
                .setSingleChoiceItems(labels.toArray(new String[0]), checked, (dialog, which) -> {
                    parentId[0] = which == 0 ? null : candidates.get(which - 1).id;
                    updateBulkParentButton(dialogBinding, parentId[0]);
                    dialog.dismiss();
                })
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    private void submitBulk(final AlertDialog dialog,
                            DialogCategoryBulkBinding dialogBinding,
                            @Nullable Long parentId) {
        List<String> names = parseNames(textOf(dialogBinding.etNames));
        if (names.isEmpty()) {
            dialogBinding.tvError.setText(R.string.maint_bulk_names_required);
            dialogBinding.tvError.setVisibility(View.VISIBLE);
            return;
        }
        dialogBinding.tvError.setVisibility(View.GONE);
        final Button positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (positive != null) {
            positive.setEnabled(false);
            positive.setText(R.string.maint_saving);
        }

        Tasks.run(() -> api().bulkCreateCategories(parentId, names),
                new Tasks.Callback<BulkCategoryResult>() {
                    @Override
                    public void onSuccess(BulkCategoryResult value) {
                        if (!isAlive()) {
                            return;
                        }
                        if (dialog.isShowing()) {
                            dialog.dismiss();
                        }
                        showMessage(getString(R.string.maint_bulk_category_saved), null, null);
                        if (value != null) {
                            showBulkResult(value);
                        }
                        loadCategories();
                    }

                    @Override
                    public void onError(ApiException error) {
                        if (!isAlive()) {
                            return;
                        }
                        if (handleAuthFailure(error)) {
                            if (dialog.isShowing()) {
                                dialog.dismiss();
                            }
                            return;
                        }
                        if (positive != null) {
                            positive.setEnabled(true);
                            positive.setText(R.string.maint_action_add_category);
                        }
                        dialogBinding.tvError.setText(error.userMessage());
                        dialogBinding.tvError.setVisibility(View.VISIBLE);
                    }
                });
    }

    private void showBulkResult(BulkCategoryResult result) {
        StringBuilder message = new StringBuilder(getString(
                R.string.maint_bulk_result_format, result.total,
                result.createdOrEmpty().size(), result.skippedOrEmpty().size(),
                result.errorsOrEmpty().size()));
        if (!result.skippedOrEmpty().isEmpty()) {
            message.append('\n').append(getString(R.string.maint_bulk_skipped_format,
                    joinLimited(result.skippedOrEmpty(), 8)));
        }
        if (!result.errorsOrEmpty().isEmpty()) {
            List<String> errorTexts = new ArrayList<>();
            for (BulkCategoryResult.BulkCategoryError error : result.errorsOrEmpty()) {
                String name = error.name == null ? "" : error.name;
                String detail = error.message == null ? "" : error.message;
                errorTexts.add(name + "：" + detail);
            }
            message.append('\n').append(getString(R.string.maint_bulk_error_format,
                    joinLimited(errorTexts, 5)));
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.maint_bulk_result_title)
                .setMessage(message)
                .setPositiveButton(R.string.action_ok, null)
                .show();
    }

    private static String joinLimited(List<String> values, int limit) {
        StringBuilder builder = new StringBuilder();
        for (int index = 0; index < values.size() && index < limit; index++) {
            if (builder.length() > 0) {
                builder.append("、");
            }
            builder.append(values.get(index));
        }
        if (values.size() > limit) {
            builder.append(" 等 ").append(values.size()).append(" 个");
        }
        return builder.toString();
    }

    private static List<String> parseNames(String raw) {
        Set<String> unique = new LinkedHashSet<>();
        if (raw != null) {
            for (String part : raw.split("[\\r\\n,，;；]+")) {
                String name = part.trim();
                if (!name.isEmpty()) {
                    unique.add(name);
                }
            }
        }
        return new ArrayList<>(unique);
    }

    // ------------------------------------------------------------------ 停用

    private void confirmDisable(final AlertDialog editDialog, @Nullable final Category category) {
        if (category == null) {
            return;
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.maint_category_disable_title)
                .setMessage(getString(R.string.maint_category_disable_message,
                        category.fullPathOrName()))
                .setPositiveButton(R.string.maint_action_disable,
                        (dialog, which) -> disableCategory(editDialog, category))
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    private void disableCategory(final AlertDialog editDialog, final Category category) {
        setDialogBusy(editDialog, true, R.string.maint_disabling);
        Tasks.run(() -> {
            api().deleteCategory(category.id);
            return Boolean.TRUE;
        }, new Tasks.Callback<Boolean>() {
            @Override
            public void onSuccess(Boolean value) {
                if (!isAlive()) {
                    return;
                }
                if (editDialog != null && editDialog.isShowing()) {
                    editDialog.dismiss();
                }
                showMessage(getString(R.string.maint_category_disabled), null, null);
                loadCategories();
            }

            @Override
            public void onError(ApiException error) {
                if (!isAlive()) {
                    return;
                }
                if (handleAuthFailure(error)) {
                    if (editDialog != null && editDialog.isShowing()) {
                        editDialog.dismiss();
                    }
                    return;
                }
                setDialogBusy(editDialog, false, R.string.maint_disabling);
                showError(error, null);
            }
        });
    }

    private void setDialogBusy(@Nullable AlertDialog dialog, boolean busy, int busyTextRes) {
        if (dialog == null || !dialog.isShowing()) {
            return;
        }
        Button positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (positive != null) {
            positive.setEnabled(!busy);
            positive.setText(busy ? busyTextRes : R.string.maint_save);
        }
        Button negative = dialog.getButton(AlertDialog.BUTTON_NEGATIVE);
        if (negative != null) {
            negative.setEnabled(!busy);
        }
        Button neutral = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
        if (neutral != null) {
            neutral.setEnabled(!busy);
        }
    }

    private static void showDialogError(DialogCategoryEditBinding dialogBinding, String message) {
        dialogBinding.tvError.setText(message);
        dialogBinding.tvError.setVisibility(View.VISIBLE);
    }

    private static void hideDialogError(DialogCategoryEditBinding dialogBinding) {
        dialogBinding.tvError.setVisibility(View.GONE);
    }

    private static String textOf(EditText editText) {
        return editText.getText() == null ? "" : editText.getText().toString().trim();
    }

    // ------------------------------------------------------------------ 列表适配器

    private interface OnCategoryClickListener {
        void onCategoryClick(Category category);
    }

    private static final class CategoryAdapter
            extends RecyclerView.Adapter<CategoryAdapter.Holder> {

        private final List<Category> items = new ArrayList<>();
        private final OnCategoryClickListener listener;

        CategoryAdapter(OnCategoryClickListener listener) {
            this.listener = listener;
        }

        void submit(List<Category> data) {
            items.clear();
            if (data != null) {
                items.addAll(data);
            }
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            ItemCategoryManageBinding itemBinding = ItemCategoryManageBinding.inflate(
                    LayoutInflater.from(parent.getContext()), parent, false);
            return new Holder(itemBinding);
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            holder.bind(items.get(position), listener);
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        static final class Holder extends RecyclerView.ViewHolder {

            private final ItemCategoryManageBinding binding;

            Holder(ItemCategoryManageBinding binding) {
                super(binding.getRoot());
                this.binding = binding;
            }

            void bind(final Category category, final OnCategoryClickListener listener) {
                Context context = binding.getRoot().getContext();
                binding.tvFullPath.setText(Format.text(category.fullPathOrName()));
                String code = category.code == null ? "" : category.code.trim();
                binding.tvCode.setText(context.getString(R.string.maint_category_code_format,
                        code.isEmpty() ? Format.EMPTY : code));
                binding.tvStatus.setText(category.active
                        ? R.string.maint_status_active : R.string.maint_status_inactive);
                binding.tvStatus.setTextColor(ContextCompat.getColor(context,
                        category.active ? R.color.stock_in : R.color.stock_out));
                binding.getRoot().setOnClickListener(view -> {
                    if (listener != null) {
                        listener.onCategoryClick(category);
                    }
                });
            }
        }
    }
}
