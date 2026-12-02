package org.fbl.ecims.model;

import com.google.gson.JsonObject;

/**
 * 一次库存变动请求，字段与 {@code POST /api/v1/components/{id}/stock/} 对齐。
 *
 * <p>校验规则与后端 {@code StockAdjustForm} 保持一致：入库 / 出库 / 退料必须填正数，
 * 盘点调整可正可负，数量不能为 0。
 */
public final class StockMovement {

    public static final String TYPE_IN = "IN";
    public static final String TYPE_OUT = "OUT";
    public static final String TYPE_ADJUST = "ADJUST";
    public static final String TYPE_RETURN = "RETURN";

    private static final String PRICE_PATTERN = "[0-9]{1,9}(\\.[0-9]{1,4})?";

    public final String recordType;
    public final Integer quantity;
    public final String unitPrice;
    public final String batchNumber;
    public final String storageLocation;
    public final String remark;

    public StockMovement(String recordType,
                         Integer quantity,
                         String unitPrice,
                         String batchNumber,
                         String storageLocation,
                         String remark) {
        this.recordType = recordType;
        this.quantity = quantity;
        this.unitPrice = trimToNull(unitPrice);
        this.batchNumber = trimToNull(batchNumber);
        this.storageLocation = trimToNull(storageLocation);
        this.remark = trimToNull(remark);
    }

    public static boolean isKnownType(String recordType) {
        return TYPE_IN.equals(recordType)
                || TYPE_OUT.equals(recordType)
                || TYPE_ADJUST.equals(recordType)
                || TYPE_RETURN.equals(recordType);
    }

    /** @return 错误提示；校验通过返回 {@code null}。 */
    public String validate() {
        if (!isKnownType(recordType)) {
            return "类型不正确";
        }
        if (quantity == null) {
            return "请填写数量";
        }
        if (quantity == 0) {
            return "数量不能为 0";
        }
        if (!TYPE_ADJUST.equals(recordType) && quantity < 0) {
            return "入库、出库、退料请填写正数数量";
        }
        if (unitPrice != null && !unitPrice.matches(PRICE_PATTERN)) {
            return "单价格式不正确（非负，最多 4 位小数）";
        }
        return null;
    }

    public JsonObject toJson() {
        JsonObject body = new JsonObject();
        body.addProperty("record_type", recordType);
        if (quantity != null) {
            body.addProperty("quantity", quantity);
        }
        if (unitPrice != null) {
            body.addProperty("unit_price", unitPrice);
        }
        if (batchNumber != null) {
            body.addProperty("batch_number", batchNumber);
        }
        if (storageLocation != null) {
            body.addProperty("storage_location", storageLocation);
        }
        if (remark != null) {
            body.addProperty("remark", remark);
        }
        return body;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
