package org.fbl.ecims;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.View;
import android.widget.EditText;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.fbl.ecims.api.ApiException;
import org.fbl.ecims.databinding.ActivityComponentEditBinding;
import org.fbl.ecims.model.Category;
import org.fbl.ecims.model.Component;
import org.fbl.ecims.model.ComponentDraft;
import org.fbl.ecims.util.Tasks;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 元件维护：新增（仅超级用户）与编辑共用一套表单。
 *
 * <p>品类下拉来自 {@code GET /categories/}；附件通过
 * {@link ActivityResultContracts.OpenDocument} 选择后由 ContentResolver 读成字节，
 * 保存时交给 {@link ComponentDraft#hasFiles()} 决定是否走 multipart。
 * 库存数量不走这里（只能通过出入库接口变更），新增时可用初始入库数量生成首条流水。
 */
public class ComponentEditActivity extends BaseActivity {

    private static final String EXTRA_COMPONENT_ID = "extra_component_id";

    /** 附件上限与后端 Django 默认上传限制保持一致。 */
    private static final int MAX_ATTACHMENT_BYTES = 5 * 1024 * 1024;

    private static final Gson PRETTY_GSON = new GsonBuilder()
            .setPrettyPrinting()
            .disableHtmlEscaping()
            .create();

    private final List<Category> categories = new ArrayList<>();

    private ActivityComponentEditBinding binding;
    private long componentId;
    private boolean creating;
    private boolean submitting;
    private boolean categoriesLoading;
    private boolean categoriesLoaded;
    private Category selectedCategory;

    private byte[] datasheetData;
    private String datasheetName;
    private String datasheetMime;
    private byte[] imageData;
    private String imageName;
    private String imageMime;

    private String datasheetServerUrl;
    private String imageServerUrl;

    private final ActivityResultLauncher<String[]> datasheetLauncher = registerForActivityResult(
            new ActivityResultContracts.OpenDocument(), this::handleDatasheetPicked);

    private final ActivityResultLauncher<String[]> imageLauncher = registerForActivityResult(
            new ActivityResultContracts.OpenDocument(), this::handleImagePicked);

    public static Intent createIntent(Context context) {
        return new Intent(context, ComponentEditActivity.class);
    }

    public static Intent editIntent(Context context, long componentId) {
        Intent intent = new Intent(context, ComponentEditActivity.class);
        intent.putExtra(EXTRA_COMPONENT_ID, componentId);
        return intent;
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!session.isLoggedIn()) {
            goToLogin();
            return;
        }

        componentId = getIntent().getLongExtra(EXTRA_COMPONENT_ID, 0L);
        creating = componentId <= 0;

        binding = ActivityComponentEditBinding.inflate(getLayoutInflater());
        enableEdgeToEdge();
        setContentView(binding.getRoot());
        applyInsets(binding.getRoot(), false);

        binding.toolbar.setNavigationOnClickListener(view -> finish());
        binding.btnSave.setOnClickListener(view -> save());
        binding.btnCategory.setOnClickListener(view -> showCategoryPicker());
        binding.btnPickDatasheet.setOnClickListener(view -> datasheetLauncher.launch(new String[]{"*/*"}));
        binding.btnPickImage.setOnClickListener(view -> imageLauncher.launch(new String[]{"image/*"}));
        binding.btnClearDatasheet.setOnClickListener(view -> clearDatasheet());
        binding.btnClearImage.setOnClickListener(view -> clearImage());

        if (creating) {
            if (!isSuperuser()) {
                toast(getString(R.string.maint_superuser_only));
                finish();
                return;
            }
            loadCategories();
            binding.toolbar.setTitle(R.string.maint_component_create_title);
            binding.tilUid.setVisibility(View.VISIBLE);
            binding.tilInitialStock.setVisibility(View.VISIBLE);
            binding.progressBar.setVisibility(View.GONE);
            binding.scrollView.setVisibility(View.VISIBLE);
            binding.chipSmd.setChecked(true);
            binding.etUnit.setText(R.string.maint_default_unit);
            updateCategoryButton();
            updateAttachmentUi(true);
            updateAttachmentUi(false);
            return;
        }

        binding.toolbar.setTitle(R.string.maint_component_edit_title);
        binding.tilUid.setVisibility(View.GONE);
        binding.tilInitialStock.setVisibility(View.GONE);
        binding.scrollView.setVisibility(View.GONE);
        binding.progressBar.setVisibility(View.VISIBLE);
        loadCategories();
        loadComponent();
    }

    private boolean isSuperuser() {
        return session.user() != null && session.user().superuser;
    }

    // ------------------------------------------------------------------ 加载

    private void loadComponent() {
        if (componentId <= 0) {
            toast(getString(R.string.error_generic));
            return;
        }
        binding.progressBar.setVisibility(View.VISIBLE);
        binding.scrollView.setVisibility(View.GONE);
        Tasks.run(() -> api().component(componentId), new Tasks.Callback<Component>() {
            @Override
            public void onSuccess(Component value) {
                if (!isAlive()) {
                    return;
                }
                binding.progressBar.setVisibility(View.GONE);
                if (value == null) {
                    showError(ApiException.network(getString(R.string.error_generic)),
                            ComponentEditActivity.this::loadComponent);
                    return;
                }
                fillForm(value);
                binding.scrollView.setVisibility(View.VISIBLE);
            }

            @Override
            public void onError(ApiException error) {
                if (!isAlive()) {
                    return;
                }
                binding.progressBar.setVisibility(View.GONE);
                if (handleAuthFailure(error)) {
                    return;
                }
                showError(error, ComponentEditActivity.this::loadComponent);
            }
        });
    }

    private void loadCategories() {
        if (categoriesLoading) {
            return;
        }
        categoriesLoading = true;
        Tasks.run(() -> api().categories(null), new Tasks.Callback<List<Category>>() {
            @Override
            public void onSuccess(List<Category> value) {
                if (!isAlive()) {
                    return;
                }
                categoriesLoading = false;
                categories.clear();
                if (value != null) {
                    categories.addAll(Category.sorted(value));
                }
                categoriesLoaded = true;
            }

            @Override
            public void onError(ApiException error) {
                if (!isAlive()) {
                    return;
                }
                categoriesLoading = false;
                if (handleAuthFailure(error)) {
                    return;
                }
                showError(error, ComponentEditActivity.this::loadCategories);
            }
        });
    }

    private void fillForm(Component component) {
        datasheetServerUrl = component.datasheetUrl;
        imageServerUrl = component.imageUrl;

        binding.etUid.setText(component.uid == null ? "" : component.uid);
        binding.etName.setText(component.name == null ? "" : component.name);
        binding.etModel.setText(component.modelNumber == null ? "" : component.modelNumber);
        binding.etManufacturer.setText(component.manufacturer == null ? "" : component.manufacturer);
        binding.etDescription.setText(component.description == null ? "" : component.description);
        binding.etPackage.setText(component.pkg == null ? "" : component.pkg);
        binding.etValue.setText(component.value == null ? "" : component.value);
        binding.etTolerance.setText(component.tolerance == null ? "" : component.tolerance);
        binding.etVoltage.setText(component.voltageRating == null ? "" : component.voltageRating);
        binding.etPower.setText(component.powerRating == null ? "" : component.powerRating);
        binding.etExtraSpecs.setText(formatExtraSpecs(component.extraSpecs));
        binding.etSafetyStock.setText(String.valueOf(component.safetyStock));
        binding.etUnit.setText(component.unit == null ? "" : component.unit);
        binding.etLocation.setText(component.storageLocation == null ? "" : component.storageLocation);
        binding.etBatch.setText(component.batchNumber == null ? "" : component.batchNumber);
        binding.etPrice.setText(component.referencePrice == null ? "" : component.referencePrice);
        binding.etSupplier.setText(component.supplier == null ? "" : component.supplier);
        binding.switchActive.setChecked(component.active);
        binding.chipGroupMount.check(chipIdFor(component.mountType));

        selectedCategory = component.category;
        updateCategoryButton();
        updateAttachmentUi(true);
        updateAttachmentUi(false);
    }

    // ------------------------------------------------------------------ 品类

    private void updateCategoryButton() {
        if (selectedCategory == null) {
            binding.btnCategory.setText(R.string.maint_category_unselected);
            return;
        }
        binding.btnCategory.setText(getString(R.string.maint_category_selected,
                selectedCategory.fullPathOrName()));
    }

    private void showCategoryPicker() {
        if (!categoriesLoaded) {
            toast(getString(R.string.category_loading));
            loadCategories();
            return;
        }
        if (categories.isEmpty()) {
            toast(getString(R.string.maint_category_empty_hint));
            return;
        }
        final List<String> labels = new ArrayList<>();
        int checked = -1;
        for (int index = 0; index < categories.size(); index++) {
            Category category = categories.get(index);
            labels.add(category.fullPathOrName());
            if (selectedCategory != null && category.id == selectedCategory.id) {
                checked = index;
            }
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.maint_category_picker_title)
                .setSingleChoiceItems(labels.toArray(new String[0]), checked, (dialog, which) -> {
                    selectedCategory = categories.get(which);
                    updateCategoryButton();
                    dialog.dismiss();
                })
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    // ------------------------------------------------------------------ 安装方式

    private static int chipIdFor(String mountType) {
        if ("THT".equals(mountType)) {
            return R.id.chipTht;
        }
        if ("OTHER".equals(mountType)) {
            return R.id.chipOther;
        }
        return R.id.chipSmd;
    }

    private String selectedMountType() {
        int checked = binding.chipGroupMount.getCheckedChipId();
        if (checked == R.id.chipTht) {
            return "THT";
        }
        if (checked == R.id.chipOther) {
            return "OTHER";
        }
        return "SMD";
    }

    // ------------------------------------------------------------------ 附件

    private void handleDatasheetPicked(@Nullable Uri uri) {
        if (uri == null) {
            return;
        }
        loadAttachment(uri, true);
    }

    private void handleImagePicked(@Nullable Uri uri) {
        if (uri == null) {
            return;
        }
        loadAttachment(uri, false);
    }

    private void loadAttachment(final Uri uri, final boolean datasheet) {
        Tasks.run(() -> readAttachment(uri), new Tasks.Callback<Attachment>() {
            @Override
            public void onSuccess(Attachment value) {
                if (!isAlive()) {
                    return;
                }
                if (value == null) {
                    toast(getString(R.string.maint_attachment_read_failed));
                    return;
                }
                if (value.error != null) {
                    toast(value.error);
                    return;
                }
                if (datasheet) {
                    datasheetData = value.data;
                    datasheetName = value.name;
                    datasheetMime = value.mime;
                } else {
                    imageData = value.data;
                    imageName = value.name;
                    imageMime = value.mime;
                }
                updateAttachmentUi(datasheet);
                toast(getString(R.string.maint_attachment_selected, value.name));
            }

            @Override
            public void onError(ApiException error) {
                if (!isAlive()) {
                    return;
                }
                showError(error, null);
            }
        });
    }

    private void clearDatasheet() {
        datasheetData = null;
        datasheetName = null;
        datasheetMime = null;
        updateAttachmentUi(true);
    }

    private void clearImage() {
        imageData = null;
        imageName = null;
        imageMime = null;
        updateAttachmentUi(false);
    }

    private void updateAttachmentUi(boolean datasheet) {
        if (datasheet) {
            if (datasheetData != null) {
                binding.tvDatasheetName.setText(datasheetName == null
                        ? getString(R.string.maint_attachment_none) : datasheetName);
            } else {
                binding.tvDatasheetName.setText(existingLabel(datasheetServerUrl));
            }
            binding.btnClearDatasheet.setEnabled(!submitting && datasheetData != null);
            return;
        }
        if (imageData != null) {
            binding.tvImageName.setText(imageName == null
                    ? getString(R.string.maint_attachment_none) : imageName);
        } else {
            binding.tvImageName.setText(existingLabel(imageServerUrl));
        }
        binding.btnClearImage.setEnabled(!submitting && imageData != null);
    }

    private CharSequence existingLabel(String url) {
        String fileName = fileNameFromUrl(url);
        if (fileName != null) {
            return getString(R.string.maint_attachment_existing_named, fileName);
        }
        if (hasText(url)) {
            return getString(R.string.maint_attachment_existing);
        }
        return getString(R.string.maint_attachment_none);
    }

    /** ContentResolver 读取：超过 5MB 直接返回错误，其余异常转成可读提示。 */
    private Attachment readAttachment(Uri uri) {
        ContentResolver resolver = getContentResolver();
        String name = queryDisplayName(resolver, uri);
        String mime = resolver.getType(uri);
        if (!hasText(mime)) {
            mime = guessMimeType(name);
        }
        InputStream input = null;
        try {
            input = resolver.openInputStream(uri);
            if (input == null) {
                return new Attachment(null, name, mime,
                        getString(R.string.maint_attachment_read_failed));
            }
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8 * 1024];
            int total = 0;
            int read;
            while ((read = input.read(chunk)) != -1) {
                total += read;
                if (total > MAX_ATTACHMENT_BYTES) {
                    return new Attachment(null, name, mime,
                            getString(R.string.maint_attachment_too_large));
                }
                buffer.write(chunk, 0, read);
            }
            byte[] data = buffer.toByteArray();
            if (data.length == 0) {
                return new Attachment(null, name, mime,
                        getString(R.string.maint_attachment_empty));
            }
            return new Attachment(data, name, mime, null);
        } catch (IOException | SecurityException error) {
            return new Attachment(null, name, mime,
                    getString(R.string.maint_attachment_read_failed));
        } finally {
            if (input != null) {
                try {
                    input.close();
                } catch (IOException ignored) {
                    // 关闭失败不影响已读取的数据
                }
            }
        }
    }

    private static String queryDisplayName(ContentResolver resolver, Uri uri) {
        String name = null;
        Cursor cursor = null;
        try {
            cursor = resolver.query(uri,
                    new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (index >= 0 && !cursor.isNull(index)) {
                    name = cursor.getString(index);
                }
            }
        } catch (RuntimeException ignored) {
            // 个别第三方 Provider 不支持查询，退回 URI 末段
        } finally {
            if (cursor != null) {
                cursor.close();
            }
        }
        if (!hasText(name)) {
            String segment = uri.getLastPathSegment();
            if (segment != null) {
                int slash = segment.lastIndexOf('/');
                name = slash >= 0 ? segment.substring(slash + 1) : segment;
            }
        }
        return hasText(name) ? name.trim() : "attachment";
    }

    private static String guessMimeType(String name) {
        String lower = name == null ? "" : name.toLowerCase(Locale.US);
        if (lower.endsWith(".pdf")) {
            return "application/pdf";
        }
        if (lower.endsWith(".png")) {
            return "image/png";
        }
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) {
            return "image/jpeg";
        }
        if (lower.endsWith(".webp")) {
            return "image/webp";
        }
        if (lower.endsWith(".txt")) {
            return "text/plain";
        }
        if (lower.endsWith(".zip")) {
            return "application/zip";
        }
        return "application/octet-stream";
    }

    private static String fileNameFromUrl(String url) {
        if (!hasText(url)) {
            return null;
        }
        String segment;
        try {
            segment = Uri.parse(url.trim()).getLastPathSegment();
            if (segment != null) {
                segment = Uri.decode(segment);
            }
        } catch (RuntimeException error) {
            return null;
        }
        return hasText(segment) ? segment.trim() : null;
    }

    // ------------------------------------------------------------------ 保存

    private void save() {
        if (submitting) {
            return;
        }

        String rawSafetyStock = textOf(binding.etSafetyStock);
        Integer safetyStock = parseInteger(rawSafetyStock);
        if (safetyStock == null && !rawSafetyStock.isEmpty()) {
            showMessage(getString(R.string.maint_integer_invalid,
                    getString(R.string.maint_field_safety_stock)), null, null);
            return;
        }

        Integer initialStock = null;
        if (creating) {
            String rawInitialStock = textOf(binding.etInitialStock);
            initialStock = parseInteger(rawInitialStock);
            if (initialStock == null && !rawInitialStock.isEmpty()) {
                showMessage(getString(R.string.maint_integer_invalid,
                        getString(R.string.maint_field_initial_stock)), null, null);
                return;
            }
        }

        JsonObject extraSpecs;
        try {
            extraSpecs = parseExtraSpecs(textOf(binding.etExtraSpecs));
        } catch (IllegalArgumentException error) {
            showMessage(error.getMessage(), null, null);
            return;
        }

        String unit = textOf(binding.etUnit);
        if (unit.isEmpty()) {
            showMessage(getString(R.string.maint_required_field,
                    getString(R.string.maint_field_unit)), null, null);
            return;
        }

        ComponentDraft draft = new ComponentDraft();
        if (creating) {
            draft.uid = textOf(binding.etUid);
            draft.initialStock = initialStock;
        }
        draft.name = textOf(binding.etName);
        draft.modelNumber = textOf(binding.etModel);
        draft.categoryId = selectedCategory == null ? null : selectedCategory.id;
        draft.manufacturer = textOf(binding.etManufacturer);
        draft.description = textOf(binding.etDescription);
        draft.packageName = textOf(binding.etPackage);
        draft.mountType = selectedMountType();
        draft.value = textOf(binding.etValue);
        draft.tolerance = textOf(binding.etTolerance);
        draft.voltageRating = textOf(binding.etVoltage);
        draft.powerRating = textOf(binding.etPower);
        draft.extraSpecs = extraSpecs;
        draft.safetyStock = safetyStock;
        draft.unit = unit;
        draft.storageLocation = textOf(binding.etLocation);
        draft.batchNumber = textOf(binding.etBatch);
        draft.referencePrice = textOf(binding.etPrice);
        draft.supplier = textOf(binding.etSupplier);
        draft.active = binding.switchActive.isChecked();
        draft.datasheet = datasheetData;
        draft.datasheetName = datasheetName;
        draft.datasheetMime = datasheetMime;
        draft.image = imageData;
        draft.imageName = imageName;
        draft.imageMime = imageMime;

        String error = draft.validate(creating);
        if (error != null) {
            showMessage(error, null, null);
            return;
        }

        final ComponentDraft payload = draft;
        final boolean isCreating = creating;
        final long id = componentId;
        setSubmitting(true);
        Tasks.run(() -> {
            if (isCreating) {
                return api().createComponent(payload);
            }
            return api().editComponent(id, payload);
        }, new Tasks.Callback<Component>() {
            @Override
            public void onSuccess(Component value) {
                if (!isAlive()) {
                    return;
                }
                setSubmitting(false);
                toast(getString(isCreating
                        ? R.string.maint_save_create_success
                        : R.string.maint_save_edit_success));
                setResult(RESULT_OK);
                finish();
            }

            @Override
            public void onError(ApiException error) {
                if (!isAlive()) {
                    return;
                }
                setSubmitting(false);
                showError(error, null);
            }
        });
    }

    private void setSubmitting(boolean value) {
        submitting = value;
        binding.btnSave.setEnabled(!value);
        binding.btnSave.setText(value ? R.string.maint_saving : R.string.maint_save);
        binding.btnPickDatasheet.setEnabled(!value);
        binding.btnPickImage.setEnabled(!value);
        binding.btnClearDatasheet.setEnabled(!value && datasheetData != null);
        binding.btnClearImage.setEnabled(!value && imageData != null);
    }

    /** 本地解析扩展参数：必须是 JSON 对象，值只能是字符串/数字/布尔。 */
    private JsonObject parseExtraSpecs(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return new JsonObject();
        }
        JsonElement element;
        try {
            element = JsonParser.parseString(raw.trim());
        } catch (RuntimeException error) {
            throw new IllegalArgumentException(
                    getString(R.string.maint_extra_specs_invalid));
        }
        if (element == null || !element.isJsonObject()) {
            throw new IllegalArgumentException(
                    getString(R.string.maint_extra_specs_invalid));
        }
        JsonObject object = element.getAsJsonObject();
        for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
            JsonElement value = entry.getValue();
            if (!hasText(entry.getKey()) || value == null || value.isJsonNull()
                    || value.isJsonObject() || value.isJsonArray()) {
                throw new IllegalArgumentException(
                        getString(R.string.maint_extra_specs_invalid));
            }
        }
        return object;
    }

    private static String formatExtraSpecs(Map<String, String> extraSpecs) {
        if (extraSpecs == null || extraSpecs.isEmpty()) {
            return "";
        }
        JsonObject object = new JsonObject();
        for (Map.Entry<String, String> entry : extraSpecs.entrySet()) {
            if (!hasText(entry.getKey()) || entry.getValue() == null) {
                continue;
            }
            object.addProperty(entry.getKey(), entry.getValue());
        }
        return object.entrySet().isEmpty() ? "" : PRETTY_GSON.toJson(object);
    }

    // ------------------------------------------------------------------ 工具

    private static Integer parseInteger(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        try {
            return Integer.valueOf(raw.trim());
        } catch (NumberFormatException error) {
            return null;
        }
    }

    private static String textOf(EditText editText) {
        return editText.getText() == null ? "" : editText.getText().toString().trim();
    }

    private static boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    /** 读取结果：error 非空表示读取失败（超限、空文件、IO 错误），data 为空。 */
    private static final class Attachment {
        final byte[] data;
        final String name;
        final String mime;
        final String error;

        Attachment(byte[] data, String name, String mime, String error) {
            this.data = data;
            this.name = name;
            this.mime = mime;
            this.error = error;
        }
    }
}
