package org.fbl.ecims.util;

import java.util.Locale;

/** 品类卡片上的 1～3 字符缩写（设计稿里的 R / C / IC / M / J / P …）。 */
public final class CategoryBadge {

    private CategoryBadge() {
    }

    public static String label(String name) {
        if (name == null || name.trim().isEmpty()) {
            return "…";
        }
        String value = name.trim();
        String lower = value.toLowerCase(Locale.ROOT);
        if (contains(value, lower, "电阻", "resistor")) {
            return "R";
        }
        if (contains(value, lower, "电容", "capacitor")) {
            return "C";
        }
        if (contains(value, lower, "芯片", "集成电路", "微控制器", "处理器", "ic ")) {
            return "IC";
        }
        if (contains(value, lower, "模块", "module")) {
            return "M";
        }
        if (contains(value, lower, "连接器", "端子", "接插件", "接口", "connector", "header", "jack")) {
            return "J";
        }
        if (contains(value, lower, "电源", "电池", "power", "adapter")) {
            return "P";
        }
        if (contains(value, lower, "传感器", "sensor")) {
            return "S";
        }
        if (contains(value, lower, "二极管", "diode")) {
            return "D";
        }
        if (contains(value, lower, "三极管", "晶体管", "transistor", "mosfet")) {
            return "Q";
        }
        if (contains(value, lower, "电感", "inductor")) {
            return "L";
        }
        if (contains(value, lower, "晶振", "晶体", "crystal", "oscillator")) {
            return "Y";
        }
        if (contains(value, lower, "开关", "按键", "switch", "button")) {
            return "K";
        }
        if (contains(value, lower, "led", "发光")) {
            return "LED";
        }
        if (contains(value, lower, "其他", "其它", "other", "misc")) {
            return "…";
        }
        return value.substring(0, 1).toUpperCase(Locale.ROOT);
    }

    private static boolean contains(String value, String lower, String... needles) {
        for (String needle : needles) {
            if (value.contains(needle) || lower.contains(needle)) {
                return true;
            }
        }
        return false;
    }
}
