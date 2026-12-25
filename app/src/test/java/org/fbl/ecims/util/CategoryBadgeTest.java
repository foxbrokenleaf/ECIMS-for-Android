package org.fbl.ecims.util;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class CategoryBadgeTest {

    @Test
    public void commonCategoryNamesMapToDesignAbbreviations() {
        assertEquals("R", CategoryBadge.label("电阻"));
        assertEquals("C", CategoryBadge.label("电容"));
        assertEquals("IC", CategoryBadge.label("芯片"));
        assertEquals("M", CategoryBadge.label("模块"));
        assertEquals("J", CategoryBadge.label("连接器"));
        assertEquals("P", CategoryBadge.label("电源"));
        assertEquals("…", CategoryBadge.label("其他"));
    }

    @Test
    public void englishAndUnknownNamesStillGetABadge() {
        assertEquals("C", CategoryBadge.label("Ceramic Capacitor"));
        assertEquals("R", CategoryBadge.label("Resistor"));
        assertEquals("S", CategoryBadge.label("传感器"));
        assertEquals("…", CategoryBadge.label(null));
        assertEquals("X", CategoryBadge.label("xyz"));
    }
}
