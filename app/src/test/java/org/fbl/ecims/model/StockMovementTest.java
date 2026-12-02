package org.fbl.ecims.model;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;

import org.junit.Test;

public class StockMovementTest {

    @Test
    public void incomingMovementIsValidAndSerialized() {
        StockMovement movement = new StockMovement(
                StockMovement.TYPE_IN, 5, "0.0100", "B2026", "A柜-3层", "补货");
        assertNull(movement.validate());

        JsonObject json = movement.toJson();
        assertEquals("IN", json.get("record_type").getAsString());
        assertEquals(5, json.get("quantity").getAsInt());
        assertEquals("0.0100", json.get("unit_price").getAsString());
        assertEquals("B2026", json.get("batch_number").getAsString());
        assertEquals("A柜-3层", json.get("storage_location").getAsString());
        assertEquals("补货", json.get("remark").getAsString());
    }

    @Test
    public void optionalFieldsAreOmittedWhenBlank() {
        StockMovement movement = new StockMovement(
                StockMovement.TYPE_OUT, 3, "  ", "", null, "   ");
        assertNull(movement.validate());
        JsonObject json = movement.toJson();
        assertFalse(json.has("unit_price"));
        assertFalse(json.has("batch_number"));
        assertFalse(json.has("storage_location"));
        assertFalse(json.has("remark"));
    }

    @Test
    public void positiveOnlyTypesRejectNegativeQuantity() {
        assertNotNull(new StockMovement(StockMovement.TYPE_IN, -1, null, null, null, null)
                .validate());
        assertNotNull(new StockMovement(StockMovement.TYPE_OUT, -1, null, null, null, null)
                .validate());
        assertNotNull(new StockMovement(StockMovement.TYPE_RETURN, -1, null, null, null, null)
                .validate());
        assertNull(new StockMovement(StockMovement.TYPE_ADJUST, -1, null, null, null, null)
                .validate());
    }

    @Test
    public void zeroAndMissingQuantityAreRejected() {
        assertNotNull(new StockMovement(StockMovement.TYPE_ADJUST, 0, null, null, null, null)
                .validate());
        assertNotNull(new StockMovement(StockMovement.TYPE_IN, null, null, null, null, null)
                .validate());
    }

    @Test
    public void unitPriceIsValidatedLikeServer() {
        assertNull(new StockMovement(StockMovement.TYPE_IN, 1, "0", null, null, null).validate());
        assertNull(new StockMovement(StockMovement.TYPE_IN, 1, "0.0001", null, null, null).validate());
        assertNull(new StockMovement(StockMovement.TYPE_IN, 1, "123456789", null, null, null).validate());
        assertNotNull(new StockMovement(StockMovement.TYPE_IN, 1, "0.00001", null, null, null).validate());
        assertNotNull(new StockMovement(StockMovement.TYPE_IN, 1, "-1", null, null, null).validate());
        assertNotNull(new StockMovement(StockMovement.TYPE_IN, 1, "abc", null, null, null).validate());
        assertNotNull(new StockMovement(StockMovement.TYPE_IN, 1, "1e5", null, null, null).validate());
    }

    @Test
    public void unknownTypeIsRejected() {
        assertNotNull(new StockMovement("LOST", 1, null, null, null, null).validate());
        assertTrue(StockMovement.isKnownType(StockMovement.TYPE_OUT));
        assertFalse(StockMovement.isKnownType(null));
    }
}
