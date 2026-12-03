package org.fbl.ecims.model;

import com.google.gson.annotations.SerializedName;

/** 标签模板（{@code /api/v1/labels/templates/}）。尺寸等 Decimal 字段是字符串。 */
public class LabelTemplate {

    public long id;
    public String name;
    public String description;

    @SerializedName("width_mm")
    public String widthMm;

    @SerializedName("height_mm")
    public String heightMm;

    @SerializedName("font_name")
    public String fontName;

    @SerializedName("margin_mm")
    public String marginMm;

    @SerializedName("line_spacing_mm")
    public String lineSpacingMm;

    @SerializedName("font_scale")
    public String fontScale;

    @SerializedName("include_qr")
    public boolean includeQr;

    @SerializedName("qr_content")
    public String qrContent;

    @SerializedName("qr_content_display")
    public String qrContentDisplay;

    @SerializedName("qr_size_mm")
    public String qrSizeMm;

    @SerializedName("qr_position")
    public String qrPosition;

    @SerializedName("qr_position_display")
    public String qrPositionDisplay;

    @SerializedName("gap_type")
    public String gapType;

    @SerializedName("gap_type_display")
    public String gapTypeDisplay;

    @SerializedName("gap_mm")
    public String gapMm;

    @SerializedName("show_value")
    public boolean showValue;

    @SerializedName("show_package")
    public boolean showPackage;

    @SerializedName("show_stock")
    public boolean showStock;

    @SerializedName("show_location")
    public boolean showLocation;

    @SerializedName("show_batch")
    public boolean showBatch;

    @SerializedName("show_manufacturer")
    public boolean showManufacturer;

    @SerializedName("show_category")
    public boolean showCategory;

    @SerializedName("default_copies")
    public int defaultCopies;

    @SerializedName("is_default")
    public boolean defaultTemplate;

    @SerializedName("is_active")
    public boolean active;

    @SerializedName("created_at")
    public String createdAt;

    @SerializedName("updated_at")
    public String updatedAt;

    public String title() {
        String size = (widthMm == null ? "?" : widthMm) + "×" + (heightMm == null ? "?" : heightMm) + "mm";
        return (name == null ? "标签模板" : name) + "（" + size + "）";
    }
}
