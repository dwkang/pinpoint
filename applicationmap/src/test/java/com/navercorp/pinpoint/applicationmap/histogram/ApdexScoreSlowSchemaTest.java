/*
 * Copyright 2026 NAVER Corp.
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

package com.navercorp.pinpoint.applicationmap.histogram;

import com.navercorp.pinpoint.common.trace.HistogramSchemas;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/**
 * The apdex of a server map LLM node, whose histogram has the SLOW schema of the LLM category: a call is satisfied up
 * to 5 s and tolerated up to 15 s, the fast and normal slots of the schema.
 */
class ApdexScoreSlowSchemaTest {

    private static final int[] SUCCESSFUL_CALLS = {4_999, 5_000, 5_001, 15_000, 15_001, 40_000};

    @Test
    void anLlmCallIsSatisfiedUpTo5sAndToleratedUpTo15s() {
        Histogram histogram = histogram(new Histogram(HistogramSchemas.SLOW_SCHEMA));

        ApdexScore apdexScore = ApdexScore.newApdexScore(histogram);

        ApdexScore.ApdexFormula formula = apdexScore.getApdexFormula();
        // 4999 ms and 5000 ms
        Assertions.assertEquals(2, formula.satisfiedCount());
        // 5001 ms and 15000 ms
        Assertions.assertEquals(2, formula.toleratingCount());
        // every call is a sample, the failed one too
        Assertions.assertEquals(histogram.getTotalCount(), formula.totalSamples());
        Assertions.assertEquals(ApdexScore.calculateApdexScore(histogram), apdexScore.getApdexScore(), 0.0001);
    }

    @Test
    void aFailedLlmCallIsNeverSatisfied() {
        Histogram histogram = new Histogram(HistogramSchemas.SLOW_SCHEMA);
        histogram.addCallCountByElapsedTime(1_000, true);

        ApdexScore apdexScore = ApdexScore.newApdexScore(histogram);

        Assertions.assertEquals(0, apdexScore.getApdexFormula().satisfiedCount());
        Assertions.assertEquals(0, apdexScore.getApdexFormula().toleratingCount());
        Assertions.assertEquals(0, apdexScore.getApdexScore(), 0.0001);
    }

    @Test
    void theSameCallsWouldAllBeFrustratedUnderTheNormalSchema() {
        // why the LLM category has a schema of its own: under the 1 s / 3 s bounds of NORMAL none of them is satisfied
        // or tolerated
        Histogram histogram = histogram(new Histogram(HistogramSchemas.NORMAL_SCHEMA));

        ApdexScore apdexScore = ApdexScore.newApdexScore(histogram);

        Assertions.assertEquals(0, apdexScore.getApdexFormula().satisfiedCount());
        Assertions.assertEquals(0, apdexScore.getApdexFormula().toleratingCount());
        Assertions.assertEquals(0, apdexScore.getApdexScore(), 0.0001);
    }

    private static Histogram histogram(Histogram histogram) {
        for (int elapsed : SUCCESSFUL_CALLS) {
            histogram.addCallCountByElapsedTime(elapsed, false);
        }
        // a call that failed fast
        histogram.addCallCountByElapsedTime(1_000, true);
        return histogram;
    }
}
