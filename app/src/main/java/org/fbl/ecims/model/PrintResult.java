package org.fbl.ecims.model;

import com.google.gson.annotations.SerializedName;

import java.util.ArrayList;
import java.util.List;

/** 提交打印结果：{@code POST /labels/print/}。 */
public class PrintResult {

    public boolean ok;
    public String message;

    @SerializedName("printer_name")
    public String printerName;

    @SerializedName("label_count")
    public int labelCount;

    @SerializedName("batch_id")
    public String batchId;

    public List<PrintRecord> records;

    public List<PrintRecord> recordsOrEmpty() {
        return records == null ? new ArrayList<>() : records;
    }
}
