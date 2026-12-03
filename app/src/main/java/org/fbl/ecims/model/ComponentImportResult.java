package org.fbl.ecims.model;

import com.google.gson.annotations.SerializedName;

import java.util.ArrayList;
import java.util.List;

/**
 * 批量导入元件结果：{@code POST /components/import/}（multipart，文件字段名 file）。
 * 每行独立事务，失败行不影响其它行。
 */
public class ComponentImportResult {

    public int total;
    public int created;
    public int failed;

    public List<RowError> errors;

    @SerializedName("errors_truncated")
    public boolean errorsTruncated;

    public List<RowError> errorsOrEmpty() {
        return errors == null ? new ArrayList<>() : errors;
    }

    public static class RowError {
        public int row;
        public String message;
        public String name;

        @SerializedName("model_number")
        public String modelNumber;
    }
}
