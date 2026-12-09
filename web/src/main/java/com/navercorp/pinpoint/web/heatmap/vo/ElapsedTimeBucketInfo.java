/*
 * Copyright 2025 NAVER Corp.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.navercorp.pinpoint.web.heatmap.vo;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * @author minwoo-jung
 */
public record ElapsedTimeBucketInfo(int min, int max, int timeInterval, List<Integer> bucketList) {

    private static final int YAXIS_CELL_MAXCOUNT = 50;
    private static final int MIN_INTERVAL_FOR_ELAPSED_TIME = 200;

    // the rows of a heatmap between the two elapsed times: each bucket is the upper bound of its row
    public static ElapsedTimeBucketInfo of(int minElapsedTime, int maxElapsedTime) {
        int timeInterval = calculateTimeInterval(minElapsedTime, maxElapsedTime);

        List<Integer> bucketList = new ArrayList<Integer>();

        // a long: next to Integer.MAX_VALUE an int wraps below the max, and the loop never ends
        long value;
        if (minElapsedTime == 0) {
            value = timeInterval;
        } else {
            value = minElapsedTime;
        }

        while (value < maxElapsedTime) {
            bucketList.add((int) value);
            value += timeInterval;
        }

        bucketList.add(maxElapsedTime);

        return new ElapsedTimeBucketInfo(bucketList, timeInterval);
    }

    private static int calculateTimeInterval(int minElapsedTime, int maxElapsedTime) {
        int range = maxElapsedTime - minElapsedTime;
        if (range <= (YAXIS_CELL_MAXCOUNT * MIN_INTERVAL_FOR_ELAPSED_TIME)) {
            return MIN_INTERVAL_FOR_ELAPSED_TIME;
        }

        if (minElapsedTime == 0) {
            return range / (YAXIS_CELL_MAXCOUNT);
        } else {
            return range / (YAXIS_CELL_MAXCOUNT - 1);
        }
    }

    public ElapsedTimeBucketInfo(List<Integer> bucketList, int timeInterval) {
        this(bucketList.get(0), bucketList.get(bucketList.size() - 1), timeInterval, Objects.requireNonNull(bucketList, "bucketList"));
    }

    public int findLargestMultipleBelow() {
        return bucketList.size() == 1 ? max : bucketList.get(bucketList.size() - 2);
    }

    @Override
    public String toString() {
        return "ElapsedTimeBucketInfo{" +
                "min=" + min +
                ", max=" + max +
                ", timeInterval=" + timeInterval +
                ", bucketList=" + bucketList +
                '}';
    }
}
