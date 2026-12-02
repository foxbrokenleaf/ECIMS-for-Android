package org.fbl.ecims.util;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class FormatTest {

    @Test
    public void dateTimeTrimsSecondsAndT() {
        assertEquals("2026-12-02 21:00", Format.dateTime("2026-12-02T21:00:00"));
        assertEquals("2026-12-02", Format.date("2026-12-02T21:00:00"));
        assertEquals(Format.EMPTY, Format.dateTime(null));
        assertEquals(Format.EMPTY, Format.dateTime("  "));
    }

    @Test
    public void moneyDropsTrailingZeros() {
        assertEquals("¥0.01", Format.money("0.0100"));
        assertEquals("¥12", Format.money("12.0000"));
        assertEquals("¥0", Format.money("0.0000"));
        assertEquals(Format.EMPTY, Format.money(null));
    }

    @Test
    public void signedQuantityShowsDirection() {
        assertEquals("+5", Format.signed(5));
        assertEquals("-5", Format.signed(-5));
        assertEquals("0", Format.signed(0));
    }
}
