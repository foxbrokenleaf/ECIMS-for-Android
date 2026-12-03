package org.fbl.ecims.model;

import java.util.LinkedHashMap;
import java.util.Map;

/** 元件列表查询参数，对应文档 7.1。 */
public final class ComponentQuery {

    public String keyword;
    public Long categoryId;
    public String mountType;
    public boolean lowStock;
    public boolean hasStock;
    public int page = 1;
    public int pageSize = 20;

    public ComponentQuery keyword(String value) {
        this.keyword = value;
        return this;
    }

    public Map<String, String> toParams() {
        Map<String, String> params = new LinkedHashMap<>();
        if (keyword != null && !keyword.trim().isEmpty()) {
            params.put("q", keyword.trim());
        }
        if (categoryId != null) {
            params.put("category", String.valueOf(categoryId));
        }
        if (mountType != null && !mountType.isEmpty()) {
            params.put("mount_type", mountType);
        }
        if (lowStock) {
            params.put("low_stock", "1");
        }
        if (hasStock) {
            params.put("has_stock", "1");
        }
        params.put("page", String.valueOf(page));
        params.put("page_size", String.valueOf(pageSize));
        return params;
    }
}
