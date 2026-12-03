package org.fbl.ecims.model;

import java.util.ArrayList;
import java.util.List;

/**
 * 批量新增子品类结果：{@code POST /categories/bulk-create/}。
 * {@code skipped} 是同名已存在而跳过的名称，{@code errors} 是超长等失败原因。
 */
public class BulkCategoryResult {

    public int total;
    public List<Category> created;
    public List<String> skipped;
    public List<BulkCategoryError> errors;

    public List<Category> createdOrEmpty() {
        return created == null ? new ArrayList<>() : created;
    }

    public List<String> skippedOrEmpty() {
        return skipped == null ? new ArrayList<>() : skipped;
    }

    public List<BulkCategoryError> errorsOrEmpty() {
        return errors == null ? new ArrayList<>() : errors;
    }

    public static class BulkCategoryError {
        public String name;
        public String message;
    }
}
