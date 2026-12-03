package org.fbl.ecims.model;

import com.google.gson.JsonObject;

/**
 * 品类新增/编辑表单。
 *
 * <p>后端用「字段是否出现」判断是否修改，因此编辑时未传的字段保持原值；
 * 这里统一发送 name/code/description/parent，parent 为空表示置顶。
 */
public final class CategoryDraft {

    public String name;
    public String code;
    public String description;
    public Long parentId;

    public String validate() {
        if (name == null || name.trim().isEmpty()) {
            return "请填写品类名称";
        }
        return null;
    }

    public JsonObject toJson() {
        JsonObject body = new JsonObject();
        body.addProperty("name", name == null ? "" : name.trim());
        body.addProperty("code", code == null ? "" : code.trim());
        body.addProperty("description", description == null ? "" : description.trim());
        if (parentId == null) {
            body.add("parent", null);
        } else {
            body.addProperty("parent", parentId);
        }
        return body;
    }
}
