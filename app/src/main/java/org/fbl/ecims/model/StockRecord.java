package org.fbl.ecims.model;

import com.google.gson.annotations.SerializedName;

/** 库存流水。出库在数据库里是负数，quantity_after 是变动后的库存快照。 */
public class StockRecord {

    public long id;

    @SerializedName("record_type")
    public String recordType;

    @SerializedName("record_type_display")
    public String recordTypeDisplay;

    public int quantity;

    @SerializedName("quantity_after")
    public int quantityAfter;

    @SerializedName("unit_price")
    public String unitPrice;

    @SerializedName("batch_number")
    public String batchNumber;

    @SerializedName("storage_location")
    public String storageLocation;

    public String remark;
    public String operator;

    @SerializedName("created_at")
    public String createdAt;

    public String typeLabel() {
        if (recordTypeDisplay != null && !recordTypeDisplay.trim().isEmpty()) {
            return recordTypeDisplay;
        }
        return recordType == null ? "" : recordType;
    }

    public boolean isIncoming() {
        return quantity > 0;
    }
}
