import React from 'react';
import * as echarts from 'echarts/core';
import { LineChart } from 'echarts/charts';
import {
  GridComponent,
  GraphicComponent,
  TooltipComponent,
  LegendComponent,
} from 'echarts/components';
import { CanvasRenderer } from 'echarts/renderers';
import { abbreviateNumber, addCommas } from '@pinpoint-fe/ui/src/utils';
import { formatInTimeZone } from 'date-fns-tz';
import { cn } from '../../../lib/utils';
import { colors } from '@pinpoint-fe/ui/src/constants';
import { useTimezone } from '@pinpoint-fe/ui/src/hooks';
import { buildBottomLegend, getGridBottom } from '../../../lib/charts/echartsLegendLayout';
import { buildEmptyMessageGraphic } from '../../../lib/charts/echartsCommonOptions';
import { formatAxisTooltip } from '../../../lib/charts/echartsTimeSeriesFormat';
import { useEChartsInstance } from '../../../lib/charts/useEChartsInstance';

echarts.use([
  LineChart,
  GridComponent,
  GraphicComponent,
  TooltipComponent,
  LegendComponent,
  CanvasRenderer,
]);

export type LoadChartDataType = {
  dates?: number[];
  [key: string]: number[] | undefined;
};

export interface LoadChartProps {
  /**
   * A series for each key besides dates, stacked in the order of the keys.
   */
  datas: LoadChartDataType;
  /**
   * The color of each series by its key. Without it, the series take the response time slot colors
   * in their order (fast, normal, delay, slow, error): the order of the keys of a histogram, whatever
   * its slot names (1s/3s/5s, 100ms/300ms/500ms, 5s/15s/30s).
   */
  chartColors?: {
    [key: string]: string;
  };
  title?: React.ReactNode;
  className?: string;
  emptyMessage?: string;
}

const SLOT_COLORS = [colors.fast, colors.normal, colors.delay, colors.slow, colors.error];

export const LoadChart = ({
  datas: chartData = {
    dates: [],
  },
  chartColors,
  title,
  className,
  emptyMessage = 'No Data',
}: LoadChartProps) => {
  const [timezone] = useTimezone();
  const { chartRef, chartInstanceRef, renderRef } = useEChartsInstance();

  // 데이터 변경 시 차트 업데이트
  React.useEffect(() => {
    if (!chartInstanceRef.current) return;

    const dates = chartData.dates || [];
    const dataKeys = Object.keys(chartData).filter((key) => key !== 'dates');
    const hasData =
      dates.length > 0 &&
      dataKeys.length > 0 &&
      dataKeys.some((key) => chartData[key] && chartData[key].length > 0);

    // 시리즈 데이터 생성
    const series = dataKeys.map((key, index) => ({
      // replaceMerge 는 id 로만 기존 시리즈를 이어 쓴다. id 가 없으면 갱신마다 시리즈와 view 를 새로 만들어
      // 등장 애니메이션을 다시 재생한다. 이름으로 주면 기존 슬롯 위치로 붙어 스택 순서가 섞이므로 순서로 준다.
      id: `slot-${index}`,
      name: key,
      type: 'line' as const,
      // 데이터 값이 0임에도 stacked area chart 에 표현되는 버그가 있어 0인 값은 아예 그려지지 않도록
      // null 로 변환한다. (https://github.com/apache/echarts/issues/16739)
      data: chartData[key]?.map((value, index) => [dates[index], value === 0 ? null : value]),
      stack: 'total',
      areaStyle: {},
      smooth: false,
      step: 'middle',
      showSymbol: false,
      lineStyle: {
        width: 0,
      },
      itemStyle: {
        color: chartColors?.[key] ?? SLOT_COLORS[index] ?? colors.fast,
      },
      emphasis: {
        focus: 'series' as const,
      },
    }));

    const render = () => {
      const chart = chartInstanceRef.current;
      if (!chart) return;

      const containerWidth = chartRef.current?.clientWidth ?? 0;
      const gridBottom = getGridBottom(dataKeys, containerWidth);

      chart.setOption(
        {
          legend: buildBottomLegend(dataKeys),
          grid: {
            top: 20,
            bottom: gridBottom,
            right: 25,
            left: 0,
          },
          xAxis: {
            type: 'time',
            boundaryGap: false,
            splitNumber: 4,
            axisLabel: {
              showMinLabel: true,
              showMaxLabel: true,
              fontSize: 10,
              formatter: (value: number) => {
                try {
                  return `${formatInTimeZone(value, timezone, 'MM.dd')}\n${formatInTimeZone(
                    value,
                    timezone,
                    'HH:mm',
                  )}`;
                } catch (error) {
                  return '';
                }
              },
            },
            zlevel: 1,
          },
          yAxis: {
            type: 'value',
            min: 0,
            axisLine: {
              show: true,
            },
            zlevel: 1,
            splitNumber: 2,
            axisLabel: {
              formatter: (value: number): string => abbreviateNumber(value, ['', 'K', 'M', 'G']),
            },
            splitLine: {
              show: true,
              lineStyle: {
                type: 'dashed',
              },
            },
          },
          tooltip: {
            trigger: 'axis',
            axisPointer: {
              type: 'line',
            },
            // 0 은 stacked area 버그 때문에 null 로 치환돼 있으므로 tooltip 에선 0 으로 표시하고,
            // 날짜 헤더는 사용자 지정 타임존을 반영한다.
            formatter: (params: unknown) =>
              formatAxisTooltip(params, (value) => addCommas(String(value)), {
                nullBehavior: 'zero',
                formatDate: (axisValue) => {
                  try {
                    return formatInTimeZone(axisValue, timezone, 'MM.dd HH:mm');
                  } catch (error) {
                    return '';
                  }
                },
              }),
          },
          series,
          graphic: buildEmptyMessageGraphic(hasData, emptyMessage, { fontSize: 14, top: '30%' }),
        },
        // 기본 병합은 시리즈를 이름으로 먼저 맞춘다. 5s 는 1s/3s/5s 에선 세 번째, 5s/15s/30s 에선 첫 번째 슬롯이라
        // 노드를 바꾸면 스택 순서가 섞이므로, 넘긴 순서 그대로 교체한다.
        { replaceMerge: ['series'] },
      );
    };

    renderRef.current = render;
    render();
  }, [chartData, chartColors, timezone, emptyMessage, chartInstanceRef, chartRef, renderRef]);

  return (
    <div className="w-full h-full">
      {title}
      <div className={cn('w-full h-full', className)} ref={chartRef}></div>
    </div>
  );
};
