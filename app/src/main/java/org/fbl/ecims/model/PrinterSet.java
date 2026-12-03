package org.fbl.ecims.model;

import com.google.gson.annotations.SerializedName;

import java.util.ArrayList;
import java.util.List;

/** 打印机检测结果：{@code GET /api/v1/labels/printers/}。 */
public class PrinterSet {

    @SerializedName("service_available")
    public boolean serviceAvailable;

    public List<PrinterInfo> printers;

    @SerializedName("default_printer")
    public String defaultPrinter;

    @SerializedName("default_printer_name")
    public String defaultPrinterName;

    public String error;

    public List<PrinterInfo> printersOrEmpty() {
        return printers == null ? new ArrayList<>() : printers;
    }

    public static class PrinterInfo {
        public String key;
        public String name;
        public int type;

        @SerializedName("type_label")
        public String typeLabel;

        public String ip;

        public String label() {
            String type = typeLabel == null ? "" : typeLabel;
            String address = ip == null ? "" : ip.trim();
            if (address.isEmpty()) {
                return name + (type.isEmpty() ? "" : "（" + type + "）");
            }
            return name + "（" + type + " · " + address + "）";
        }
    }
}
