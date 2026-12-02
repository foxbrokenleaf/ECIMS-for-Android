package org.fbl.ecims.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ScanPayloadTest {

    private static final String UID = "e001a0e7-07c8-400d-863b-22ab15f605ac";

    @Test
    public void rawUidIsNormalizedToLowerCase() {
        assertTrue(ScanPayload.isUuid(UID));
        assertEquals(UID, ScanPayload.extractUid(UID));
        assertEquals(UID, ScanPayload.extractUid(UID.toUpperCase()));
        assertEquals(UID, ScanPayload.extractUid("  " + UID + "\n"));
    }

    @Test
    public void uidInsideUrlIsExtracted() {
        assertEquals(UID, ScanPayload.extractUid(
                "http://192.168.1.10:8000/api/v1/components/uid/" + UID + "/"));
        assertEquals(UID, ScanPayload.extractUid("ECIMS|" + UID + "|A柜-3层"));
    }

    @Test
    public void plainTextIsNotTreatedAsUid() {
        assertNull(ScanPayload.extractUid("RC0603-10K"));
        assertNull(ScanPayload.extractUid("http://192.168.1.10:8000/"));
        assertNull(ScanPayload.extractUid("   "));
        assertNull(ScanPayload.extractUid(null));
        assertFalse(ScanPayload.isUuid("e001a0e707c8400d863b22ab15f605ac"));
    }

    @Test
    public void searchKeywordIsTrimmed() {
        assertEquals("RC0603-10K", ScanPayload.searchKeyword("  RC0603-10K  "));
        assertNull(ScanPayload.searchKeyword("   "));
        assertNull(ScanPayload.searchKeyword(null));
    }
}
