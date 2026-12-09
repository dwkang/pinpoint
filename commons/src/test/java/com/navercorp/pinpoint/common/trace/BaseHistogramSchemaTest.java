/*
 * Copyright 2025 NAVER Corp.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.navercorp.pinpoint.common.trace;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;


class BaseHistogramSchemaTest {

    @Test
    void findHistogramSlot() {
        HistogramSchema schema = HistogramSchemas.NORMAL_SCHEMA;

        HistogramSlot fastSuccess = schema.findHistogramSlot(1000, false);
        Assertions.assertEquals(schema.getFastSlot(), fastSuccess);

        HistogramSlot fastFailed = schema.findHistogramSlot(1000, true);
        Assertions.assertEquals(schema.getFastErrorSlot(), fastFailed);
    }

    @Test
    void slowSchema() {
        HistogramSchema schema = HistogramSchemas.SLOW_SCHEMA;
        Assertions.assertEquals(Schema.SLOW, schema.getSchema());
        Assertions.assertEquals(Schema.SLOW, Schema.getSchema(schema.getTypeCode()));

        Assertions.assertEquals(SlotCode.S_FAST, schema.findHistogramSlot(0, false).getSlotCode());
        Assertions.assertEquals(SlotCode.S_FAST, schema.findHistogramSlot(4999, false).getSlotCode());
        Assertions.assertEquals(SlotCode.S_FAST, schema.findHistogramSlot(5000, false).getSlotCode());
        Assertions.assertEquals(SlotCode.S_NORMAL, schema.findHistogramSlot(5001, false).getSlotCode());
        Assertions.assertEquals(SlotCode.S_NORMAL, schema.findHistogramSlot(15000, false).getSlotCode());
        Assertions.assertEquals(SlotCode.S_SLOW, schema.findHistogramSlot(15001, false).getSlotCode());
        Assertions.assertEquals(SlotCode.S_SLOW, schema.findHistogramSlot(30000, false).getSlotCode());
        Assertions.assertEquals(SlotCode.S_VERY_SLOW, schema.findHistogramSlot(30001, false).getSlotCode());
        Assertions.assertEquals(SlotCode.S_VERY_SLOW, schema.findHistogramSlot(Integer.MAX_VALUE, false).getSlotCode());

        Assertions.assertEquals(SlotCode.S_FAST_ERROR, schema.findHistogramSlot(5000, true).getSlotCode());
        Assertions.assertEquals(SlotCode.S_NORMAL_ERROR, schema.findHistogramSlot(5001, true).getSlotCode());
        Assertions.assertEquals(SlotCode.S_SLOW_ERROR, schema.findHistogramSlot(30000, true).getSlotCode());
        Assertions.assertEquals(SlotCode.S_VERY_SLOW_ERROR, schema.findHistogramSlot(30001, true).getSlotCode());

        Assertions.assertEquals("5s", schema.getFastSlot().getSlotName());
        Assertions.assertEquals("15s", schema.getNormalSlot().getSlotName());
        Assertions.assertEquals("30s", schema.getSlowSlot().getSlotName());
        Assertions.assertEquals("Slow", schema.getVerySlowSlot().getSlotName());
        // Histogram.addCallCount() tells the error slots apart by size
        Assertions.assertTrue(schema.getVerySlowErrorSlot().getSlotTime() < schema.getSlowErrorSlot().getSlotTime());
        Assertions.assertTrue(schema.getSlowSlot().getSlotTime() < schema.getMaxStatSlot().getSlotTime());
    }

    @Test
    void slotCodesAreUnique() {
        for (SlotCode slotCode : SlotCode.values()) {
            Assertions.assertSame(slotCode, SlotCode.findByCode(slotCode.code()));
        }
    }

    @Test
    void unknownSlotCodeIsNull() {
        Assertions.assertNull(SlotCode.findByCode((byte) 99));
    }
}