package org.fbl.ecims.model;

import com.google.gson.JsonObject;

/**
 * 提交申请的表单数据。三种 kind 的必填规则与后端表单一致：
 * <ul>
 *   <li>入库：库内元件 / 自定义名称二选一；</li>
 *   <li>使用：必须选库内元件，数量不超过库存（服务端还会再校验）；</li>
 *   <li>报损：必须关联一条已通过的使用申请，数量取自该申请。</li>
 * </ul>
 */
public final class RequisitionDraft {

    public Long componentId;
    public String customName;
    public String customModel;
    public Integer quantity;
    public String reason;
    public String purpose;
    public Long relatedOutboundId;

    /** @return 错误提示；通过返回 {@code null}。 */
    public String validate(String kind) {
        if (Requisition.KIND_DAMAGE.equals(kind)) {
            if (relatedOutboundId == null) {
                return "请选择已通过的使用申请";
            }
            return null;
        }
        if (Requisition.KIND_OUTBOUND.equals(kind)) {
            if (componentId == null) {
                return "请选择元件";
            }
        } else {
            boolean hasComponent = componentId != null;
            boolean hasCustom = customName != null && !customName.trim().isEmpty();
            if (hasComponent && hasCustom) {
                return "库内元件与自定义名称只能二选一";
            }
            if (!hasComponent && !hasCustom) {
                return "请选择库内元件，或填写自定义元件名称";
            }
        }
        if (quantity == null) {
            return "请填写数量";
        }
        if (quantity <= 0) {
            return "数量必须大于 0";
        }
        return null;
    }

    public JsonObject toJson(String kind) {
        JsonObject body = new JsonObject();
        if (Requisition.KIND_DAMAGE.equals(kind)) {
            if (relatedOutboundId != null) {
                body.addProperty("related_outbound", relatedOutboundId);
            }
            addIfPresent(body, "reason", reason);
            return body;
        }
        if (componentId != null) {
            body.addProperty("component", componentId);
        } else {
            addIfPresent(body, "custom_name", customName);
            addIfPresent(body, "custom_model", customModel);
        }
        if (quantity != null) {
            body.addProperty("quantity", quantity);
        }
        if (Requisition.KIND_OUTBOUND.equals(kind)) {
            addIfPresent(body, "purpose", purpose);
        } else {
            addIfPresent(body, "reason", reason);
        }
        return body;
    }

    private static void addIfPresent(JsonObject body, String name, String value) {
        if (value != null && !value.trim().isEmpty()) {
            body.addProperty(name, value.trim());
        }
    }
}
