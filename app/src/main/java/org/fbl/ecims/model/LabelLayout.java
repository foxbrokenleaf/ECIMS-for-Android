package org.fbl.ecims.model;

import com.google.gson.annotations.SerializedName;

import java.util.List;

/** 标签版面：与真实打印共用同一套排版结果，单位 mm。 */
public class LabelLayout {

    public double width;
    public double height;
    public double margin;

    @SerializedName("line_spacing")
    public double lineSpacing;

    @SerializedName("gap_mm")
    public double gapMm;

    public List<LabelLine> lines;
    public LabelQr qr;

    public static class LabelLine {
        public String text;
        public double x;
        public double y;
        public double width;
        public double height;

        @SerializedName("font_height")
        public double fontHeight;
    }

    public static class LabelQr {
        public String content;
        public double x;
        public double y;
        public double size;
    }
}
