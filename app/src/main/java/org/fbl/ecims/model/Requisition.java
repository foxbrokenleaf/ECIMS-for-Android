package org.fbl.ecims.model;

import com.google.gson.annotations.SerializedName;

/**
 * 申请单，三种 kind 共用：{@code inbound} 入库 / {@code outbound} 使用 / {@code damage} 报损。
 */
public class Requisition {

    public static final String KIND_INBOUND = "inbound";
    public static final String KIND_OUTBOUND = "outbound";
    public static final String KIND_DAMAGE = "damage";

    public static final String STATUS_PENDING = "pending";
    public static final String STATUS_APPROVED = "approved";
    public static final String STATUS_REJECTED = "rejected";
    public static final String STATUS_CANCELED = "canceled";

    public long id;

    @SerializedName("apply_no")
    public String applyNo;

    @SerializedName("display_no")
    public String displayNo;

    public String kind;
    public String status;

    @SerializedName("status_display")
    public String statusDisplay;

    public String applicant;
    public ComponentBrief component;

    @SerializedName("custom_name")
    public String customName;

    @SerializedName("custom_model")
    public String customModel;

    public int quantity;
    public String reason;
    public String purpose;

    @SerializedName("related_outbound")
    public RelatedOutbound relatedOutbound;

    public String reviewer;

    @SerializedName("review_note")
    public String reviewNote;

    @SerializedName("created_at")
    public String createdAt;

    @SerializedName("reviewed_at")
    public String reviewedAt;

    public String number() {
        return displayNo != null && !displayNo.trim().isEmpty() ? displayNo : applyNo;
    }

    public String componentLabel() {
        if (component != null) {
            String name = component.name == null ? "" : component.name;
            String model = component.modelNumber == null ? "" : component.modelNumber;
            if (model.isEmpty()) {
                return name;
            }
            return model + (name.isEmpty() ? "" : " · " + name);
        }
        String custom = customName == null ? "" : customName.trim();
        if (customModel != null && !customModel.trim().isEmpty()) {
            return custom + " · " + customModel.trim();
        }
        return custom;
    }

    public String statusLabel() {
        if (statusDisplay != null && !statusDisplay.trim().isEmpty()) {
            return statusDisplay;
        }
        if (STATUS_APPROVED.equals(status)) {
            return "已通过";
        }
        if (STATUS_REJECTED.equals(status)) {
            return "已驳回";
        }
        if (STATUS_CANCELED.equals(status)) {
            return "已取消";
        }
        return "待审批";
    }

    public String kindLabel() {
        if (KIND_OUTBOUND.equals(kind)) {
            return "使用申请";
        }
        if (KIND_DAMAGE.equals(kind)) {
            return "报损申请";
        }
        return "入库申请";
    }

    public boolean pending() {
        return STATUS_PENDING.equals(status);
    }

    public static String kindLabel(String kind) {
        Requisition probe = new Requisition();
        probe.kind = kind;
        return probe.kindLabel();
    }

    public static class ComponentBrief {
        public long id;
        public String uid;
        public String name;

        @SerializedName("model_number")
        public String modelNumber;
    }

    public static class RelatedOutbound {
        public long id;

        @SerializedName("apply_no")
        public String applyNo;
    }
}
