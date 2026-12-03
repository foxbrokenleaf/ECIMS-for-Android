package org.fbl.ecims.model;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;

/** 提交标签打印：元件列表 + 模板 + 份数 + 打印机。 */
public final class PrintRequest {

    public final List<Long> componentIds = new ArrayList<>();
    public Long templateId;
    public int copies = 1;
    public String printer = "";

    public JsonObject toJson() {
        JsonObject body = new JsonObject();
        JsonArray ids = new JsonArray();
        for (Long id : componentIds) {
            if (id != null) {
                ids.add(id);
            }
        }
        body.add("components", ids);
        if (templateId != null) {
            body.addProperty("template", templateId);
        }
        body.addProperty("copies", copies);
        if (printer != null && !printer.trim().isEmpty()) {
            body.addProperty("printer", printer.trim());
        }
        return body;
    }

    /** 单次最多 500 张（后端限制）。 */
    public String validate() {
        if (componentIds.isEmpty()) {
            return "请选择需要打印的元件";
        }
        if (templateId == null) {
            return "请选择标签模板";
        }
        long count = 0;
        for (Long id : componentIds) {
            if (id != null) {
                count++;
            }
        }
        if (count * Math.max(copies, 1) > 500) {
            return "单次最多打印 500 张标签";
        }
        if (copies < 1 || copies > 100) {
            return "每个元件 1～100 份";
        }
        return null;
    }
}
