package org.fbl.ecims.model;

import com.google.gson.annotations.SerializedName;

import java.util.ArrayList;
import java.util.List;

/** 品类（扁平结构，按 parentId 自行组树）。 */
public class Category {

    public long id;
    public String name;
    public String code;

    @SerializedName("parent_id")
    public Long parentId;

    @SerializedName("full_path")
    public String fullPath;

    @SerializedName("is_active")
    public boolean active;

    public String fullPathOrName() {
        if (fullPath != null && !fullPath.trim().isEmpty()) {
            return fullPath;
        }
        return name == null ? "" : name;
    }

    /** 按 full_path 排序，方便在对话框里直观展示层级。 */
    public static List<Category> sorted(List<Category> categories) {
        List<Category> copy = new ArrayList<>();
        if (categories != null) {
            copy.addAll(categories);
        }
        java.util.Collections.sort(copy, (left, right) ->
                left.fullPathOrName().compareToIgnoreCase(right.fullPathOrName()));
        return copy;
    }
}
