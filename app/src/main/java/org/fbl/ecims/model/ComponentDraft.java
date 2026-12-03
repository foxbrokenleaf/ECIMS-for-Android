package org.fbl.ecims.model;

import com.google.gson.JsonObject;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 元件新增/编辑表单。金额、库存等按后端字段类型发送：
 * 数字字段用 JSON 数字，金额用字符串，扩展参数用 JSON 对象。
 * 带附件时改用 multipart（{@link #toFormFields()}）。
 */
public final class ComponentDraft {

    private static final String PRICE_PATTERN = "[0-9]{1,8}(\\.[0-9]{1,4})?";

    public String uid;
    public String name;
    public String modelNumber;
    public Long categoryId;
    public String manufacturer;
    public String description;
    public String packageName;
    public String mountType;
    public String value;
    public String tolerance;
    public String voltageRating;
    public String powerRating;
    public JsonObject extraSpecs;
    public Integer safetyStock;
    public String unit;
    public String storageLocation;
    public String batchNumber;
    public String referencePrice;
    public String supplier;
    public boolean active = true;
    public Integer initialStock;

    /** 附件（可空）；有值时提交 multipart。 */
    public byte[] datasheet;
    public String datasheetName;
    public String datasheetMime;
    public byte[] image;
    public String imageName;
    public String imageMime;

    public boolean hasFiles() {
        return datasheet != null || image != null;
    }

    /** @return 错误提示；通过返回 {@code null}。 */
    public String validate(boolean creating) {
        if (name == null || name.trim().isEmpty()) {
            return "请填写元件名称";
        }
        if (modelNumber == null || modelNumber.trim().isEmpty()) {
            return "请填写型号/料号";
        }
        if (categoryId == null) {
            return "请选择品类";
        }
        if (!ComponentDraft.isMountType(mountType)) {
            return "请选择安装方式";
        }
        if (safetyStock != null && safetyStock < 0) {
            return "安全库存不能为负数";
        }
        if (creating && initialStock != null && initialStock < 0) {
            return "初始入库数量不能为负数";
        }
        if (referencePrice != null && !referencePrice.trim().isEmpty()
                && !referencePrice.trim().matches(PRICE_PATTERN)) {
            return "参考单价格式不正确（非负，最多 4 位小数）";
        }
        return null;
    }

    public static boolean isMountType(String value) {
        return "SMD".equals(value) || "THT".equals(value) || "OTHER".equals(value);
    }

    public JsonObject toJson(boolean creating) {
        JsonObject body = new JsonObject();
        body.addProperty("name", trim(name));
        body.addProperty("model_number", trim(modelNumber));
        if (categoryId != null) {
            body.addProperty("category", categoryId);
        }
        body.addProperty("manufacturer", trim(manufacturer));
        body.addProperty("description", trim(description));
        body.addProperty("package", trim(packageName));
        body.addProperty("mount_type", trim(mountType));
        body.addProperty("value", trim(value));
        body.addProperty("tolerance", trim(tolerance));
        body.addProperty("voltage_rating", trim(voltageRating));
        body.addProperty("power_rating", trim(powerRating));
        body.add("extra_specs", extraSpecs == null ? new JsonObject() : extraSpecs);
        body.addProperty("safety_stock", safetyStock == null ? 0 : safetyStock);
        body.addProperty("unit", trim(unit));
        body.addProperty("storage_location", trim(storageLocation));
        body.addProperty("batch_number", trim(batchNumber));
        body.addProperty("reference_price",
                referencePrice == null || referencePrice.trim().isEmpty()
                        ? "0.0000" : referencePrice.trim());
        body.addProperty("supplier", trim(supplier));
        body.addProperty("is_active", active);
        if (creating) {
            if (uid != null && !uid.trim().isEmpty()) {
                body.addProperty("uid", uid.trim());
            }
            if (initialStock != null) {
                body.addProperty("initial_stock", initialStock);
            }
        }
        return body;
    }

    /** multipart 的文本字段（不含文件）。 */
    public Map<String, String> toFormFields(boolean creating) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("name", trim(name));
        fields.put("model_number", trim(modelNumber));
        if (categoryId != null) {
            fields.put("category", String.valueOf(categoryId));
        }
        fields.put("manufacturer", trim(manufacturer));
        fields.put("description", trim(description));
        fields.put("package", trim(packageName));
        fields.put("mount_type", trim(mountType));
        fields.put("value", trim(value));
        fields.put("tolerance", trim(tolerance));
        fields.put("voltage_rating", trim(voltageRating));
        fields.put("power_rating", trim(powerRating));
        fields.put("extra_specs", extraSpecs == null ? "{}" : extraSpecs.toString());
        fields.put("safety_stock", String.valueOf(safetyStock == null ? 0 : safetyStock));
        fields.put("unit", trim(unit));
        fields.put("storage_location", trim(storageLocation));
        fields.put("batch_number", trim(batchNumber));
        fields.put("reference_price",
                referencePrice == null || referencePrice.trim().isEmpty()
                        ? "0.0000" : referencePrice.trim());
        fields.put("supplier", trim(supplier));
        fields.put("is_active", active ? "true" : "false");
        if (creating) {
            if (uid != null && !uid.trim().isEmpty()) {
                fields.put("uid", uid.trim());
            }
            if (initialStock != null) {
                fields.put("initial_stock", String.valueOf(initialStock));
            }
        }
        return fields;
    }

    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }
}
