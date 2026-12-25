package org.fbl.ecims.model;

import com.google.gson.JsonElement;
import com.google.gson.annotations.SerializedName;

import java.util.List;

/** 元件，对应文档 7.1 / 7.2 的字段。 */
public class Component {

    public long id;
    public String uid;
    public String name;

    @SerializedName("model_number")
    public String modelNumber;

    public Category category;
    public String manufacturer;
    public String description;

    @SerializedName("package")
    public String pkg;

    @SerializedName("mount_type")
    public String mountType;

    @SerializedName("mount_type_display")
    public String mountTypeDisplay;

    public String value;
    public String tolerance;

    @SerializedName("voltage_rating")
    public String voltageRating;

    @SerializedName("power_rating")
    public String powerRating;

    /**
     * 扩展参数。接口约定是对象，但历史数据里值可能是字符串 / 数字 / 数组 / 对象，
     * 因此保留原始 JSON，避免按 String 强解析导致整个列表加载失败。
     */
    @SerializedName("extra_specs")
    public JsonElement extraSpecs;

    @SerializedName("stock_quantity")
    public int stockQuantity;

    @SerializedName("safety_stock")
    public int safetyStock;

    public String unit;

    @SerializedName("is_low_stock")
    public boolean lowStock;

    @SerializedName("storage_location")
    public String storageLocation;

    @SerializedName("batch_number")
    public String batchNumber;

    @SerializedName("reference_price")
    public String referencePrice;

    public String supplier;

    @SerializedName("is_active")
    public boolean active = true;

    @SerializedName("created_by")
    public String createdBy;

    @SerializedName("created_at")
    public String createdAt;

    @SerializedName("updated_at")
    public String updatedAt;

    @SerializedName("datasheet_url")
    public String datasheetUrl;

    @SerializedName("image_url")
    public String imageUrl;

    /** 仅详情接口返回（最近 20 条）。 */
    @SerializedName("stock_records")
    public List<StockRecord> stockRecords;

    public String unitOrEmpty() {
        return unit == null ? "" : unit;
    }

    public String categoryPath() {
        return category == null ? "" : category.fullPathOrName();
    }
}
