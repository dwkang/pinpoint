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

package com.navercorp.pinpoint.web.heatmap.service;

import com.navercorp.pinpoint.common.timeseries.window.TimeWindow;
import com.navercorp.pinpoint.common.server.util.StringPrecondition;
import com.navercorp.pinpoint.web.heatmap.dao.HeatmapChartDao;
import com.navercorp.pinpoint.web.heatmap.util.TimeSeriesBuilder;
import com.navercorp.pinpoint.web.heatmap.vo.ElapsedTimeBucketInfo;
import com.navercorp.pinpoint.web.heatmap.vo.HeatMapData;
import com.navercorp.pinpoint.web.heatmap.vo.HeatmapAgentSearchKey;
import com.navercorp.pinpoint.web.heatmap.vo.HeatmapCell;
import com.navercorp.pinpoint.web.heatmap.vo.HeatmapResultCell;
import com.navercorp.pinpoint.web.heatmap.vo.HeatmapSearchKey;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * @author minwoo-jung
 */
@Service
public class HeatmapChartServiceImpl implements HeatmapChartService {

    private final Logger logger = LogManager.getLogger(this.getClass());

    private static final String POSTFIX_SORT_KEY_SUCCESS = "#suc";
    private static final String POSTFIX_SORT_KEY_FAIL = "#fal";
    // result column values, same as the sortKey suffix
    private static final String RESULT_SUCCESS = "suc";
    private static final String RESULT_FAIL = "fal";

    private final HeatmapChartDao heatmapChartDao;
    private final String applicationTableName;
    private final String agentTableName;

    public HeatmapChartServiceImpl(HeatmapChartDao heatmapChartDao,
                                   @Value("${pinpoint.web.heatmap.application.table.name:heatmapStatApp}") String applicationTableName,
                                   @Value("${pinpoint.web.heatmap.agent.table.name:heatmapStat}") String agentTableName) {
        this.heatmapChartDao = Objects.requireNonNull(heatmapChartDao,"heatmapChartDao");
        this.applicationTableName = StringPrecondition.requireHasLength(applicationTableName, "applicationTableName");
        this.agentTableName = StringPrecondition.requireHasLength(agentTableName, "agentTableName");
    }

    @Override
    public HeatMapData getHeatmapAppData(String serviceName, String applicationName, TimeWindow timeWindow, int minElapsedTime, int maxElapsedTime) {
        ElapsedTimeBucketInfo elapsedTimeBucketInfo = ElapsedTimeBucketInfo.of(minElapsedTime, maxElapsedTime);
        String sortKeyPrefix = serviceName + "#" +applicationName;
        HeatmapSearchKey heatmapSearchKey = new HeatmapSearchKey(applicationTableName,
                                                                 sortKeyPrefix + POSTFIX_SORT_KEY_SUCCESS,
                                                                 timeWindow,
                                                                 elapsedTimeBucketInfo.timeInterval(),
                                                                 elapsedTimeBucketInfo.min(),
                                                                 elapsedTimeBucketInfo.max(),
                                                                 elapsedTimeBucketInfo.findLargestMultipleBelow(),
                                                                 elapsedTimeBucketInfo.bucketList().size());
        List<HeatmapCell> successHeatmapAppData = heatmapChartDao.getHeatmapAppData(heatmapSearchKey);

        heatmapSearchKey = new HeatmapSearchKey(applicationTableName,
                                                sortKeyPrefix + POSTFIX_SORT_KEY_FAIL,
                                                timeWindow,
                                                elapsedTimeBucketInfo.timeInterval(),
                                                elapsedTimeBucketInfo.min(),
                                                elapsedTimeBucketInfo.max(),
                                                elapsedTimeBucketInfo.findLargestMultipleBelow(),
                                                elapsedTimeBucketInfo.bucketList().size());
        List<HeatmapCell> failHeatmapAppData = heatmapChartDao.getHeatmapAppData(heatmapSearchKey);

        return createHeatmapData(timeWindow, successHeatmapAppData, failHeatmapAppData, elapsedTimeBucketInfo);
    }

    @Override
    public HeatMapData getHeatmapDataFromAgentTable(String serviceName, String applicationName, String agentId, TimeWindow timeWindow, int minElapsedTime, int maxElapsedTime) {
        ElapsedTimeBucketInfo bucketInfo = ElapsedTimeBucketInfo.of(minElapsedTime, maxElapsedTime);
        HeatmapAgentSearchKey searchKey = new HeatmapAgentSearchKey(agentTableName, serviceName, applicationName, agentId,
                timeWindow, bucketInfo);
        List<HeatmapResultCell> resultCells = heatmapChartDao.getHeatmapDataFromAgentTable(searchKey);

        List<HeatmapCell> successData = filterByResult(resultCells, RESULT_SUCCESS);
        List<HeatmapCell> failData = filterByResult(resultCells, RESULT_FAIL);
        return createHeatmapData(timeWindow, successData, failData, bucketInfo);
    }

    private List<HeatmapCell> filterByResult(List<HeatmapResultCell> resultCells, String result) {
        List<HeatmapCell> cells = new ArrayList<>(resultCells.size());
        for (HeatmapResultCell resultCell : resultCells) {
            if (result.equals(resultCell.result())) {
                cells.add(resultCell.toHeatmapCell());
            }
        }
        return cells;
    }

    private HeatMapData createHeatmapData(TimeWindow timeWindow, List<HeatmapCell> successHeatmapAppData, List<HeatmapCell> failHeatmapAppData, ElapsedTimeBucketInfo elapsedTimeBucketInfo) {
        TimeSeriesBuilder timeSeriesBuilder = new TimeSeriesBuilder(successHeatmapAppData, failHeatmapAppData, timeWindow, elapsedTimeBucketInfo.bucketList());
        return timeSeriesBuilder.createHeatMapData();
    }

}
