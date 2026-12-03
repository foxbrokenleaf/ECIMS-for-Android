package org.fbl.ecims.model;

import com.google.gson.annotations.SerializedName;

import java.util.ArrayList;
import java.util.List;

/**
 * 批量删除元件结果：{@code POST /components/bulk-delete/}。
 * 被申请单引用的元件无法删除，会出现在 {@code protected} 里。
 */
public class BulkDeleteResult {

    public String detail;
    public int deleted;
    public int requested;

    /** JSON 字段名是 {@code protected}（Java 关键字），所以映射到 protectedList。 */
    @SerializedName("protected")
    public List<ProtectedComponent> protectedList;

    public List<ProtectedComponent> protectedOrEmpty() {
        return protectedList == null ? new ArrayList<>() : protectedList;
    }

    public static class ProtectedComponent {
        public long id;

        @SerializedName("model_number")
        public String modelNumber;
    }
}
