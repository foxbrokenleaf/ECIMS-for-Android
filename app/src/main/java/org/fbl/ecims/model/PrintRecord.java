package org.fbl.ecims.model;

import com.google.gson.annotations.SerializedName;

/** 一条标签打印记录。 */
public class PrintRecord {

    public long id;

    @SerializedName("batch_id")
    public String batchId;

    @SerializedName("component_id")
    public Long componentId;

    @SerializedName("component_name")
    public String componentName;

    @SerializedName("component_model")
    public String componentModel;

    @SerializedName("component_uid")
    public String componentUid;

    @SerializedName("template_id")
    public Long templateId;

    @SerializedName("template_name")
    public String templateName;

    public int copies;

    @SerializedName("printer_name")
    public String printerName;

    public String status;
    public String message;
    public String operator;

    @SerializedName("status_display")
    public String statusDisplay;

    @SerializedName("created_at")
    public String createdAt;

    public boolean success() {
        return "success".equals(status);
    }

    public String statusLabel() {
        if (statusDisplay != null && !statusDisplay.trim().isEmpty()) {
            return statusDisplay;
        }
        return success() ? "打印成功" : "打印失败";
    }
}
