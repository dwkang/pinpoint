import { beforeEach, describe, expect, test, vi } from 'vitest';
import { render } from '@testing-library/react';

// echarts 와 인스턴스 훅은 모킹해, LoadChart 가 chart.setOption 에 넘기는 시리즈(색, id)와 병합 옵션만 본다.
const mockSetOption = vi.fn();

vi.mock('echarts/core', () => ({ use: vi.fn() }));
vi.mock('echarts/charts', () => ({ LineChart: {} }));
vi.mock('echarts/components', () => ({
  GridComponent: {},
  GraphicComponent: {},
  TooltipComponent: {},
  LegendComponent: {},
}));
vi.mock('echarts/renderers', () => ({ CanvasRenderer: {} }));
vi.mock('@pinpoint-fe/ui/src/hooks', () => ({ useTimezone: () => ['UTC'] }));
vi.mock('../../../lib/charts/useEChartsInstance', () => ({
  useEChartsInstance: () => ({
    chartRef: { current: null },
    chartInstanceRef: { current: { setOption: mockSetOption } },
    renderRef: { current: null },
  }),
}));

import { colors } from '@pinpoint-fe/ui/src/constants';
import { LoadChart, LoadChartDataType } from './LoadChart';

const seriesColors = (datas: LoadChartDataType, chartColors?: { [key: string]: string }) => {
  mockSetOption.mockClear();
  render(<LoadChart datas={datas} chartColors={chartColors} />);
  const [option] = mockSetOption.mock.calls[0];
  return option.series.map((s: { name: string; itemStyle: { color: string } }) => [
    s.name,
    s.itemStyle.color,
  ]);
};

describe('LoadChart', () => {
  beforeEach(() => {
    mockSetOption.mockClear();
  });

  test('should color the slots by their order whatever their names', () => {
    // NORMAL: 5s is the slow slot
    expect(
      seriesColors({ dates: [1], '1s': [1], '3s': [1], '5s': [1], Slow: [1], Error: [1] }),
    ).toEqual([
      ['1s', colors.fast],
      ['3s', colors.normal],
      ['5s', colors.delay],
      ['Slow', colors.slow],
      ['Error', colors.error],
    ]);
    // SLOW: 5s is the fast slot, and 15s and 30s are drawn too
    expect(
      seriesColors({ dates: [1], '5s': [1], '15s': [1], '30s': [1], Slow: [1], Error: [1] }),
    ).toEqual([
      ['5s', colors.fast],
      ['15s', colors.normal],
      ['30s', colors.delay],
      ['Slow', colors.slow],
      ['Error', colors.error],
    ]);
  });

  test('should replace the series so that the ones the new data lacks are removed', () => {
    // the default merge keeps drawing a series the new data does not have (no data, a missing slot)
    render(<LoadChart datas={{ dates: [1], '5s': [1], '15s': [1], '30s': [1], Slow: [1] }} />);

    const [, mergeArg] = mockSetOption.mock.calls[0];
    expect(mergeArg).toEqual({ replaceMerge: ['series'] });
  });

  test('should give the series ids by slot so that an update reuses them', () => {
    // without ids replaceMerge recreates every series; ids by key would map 5s to its old third slot
    const { rerender } = render(
      <LoadChart datas={{ dates: [1], '1s': [1], '3s': [1], '5s': [1], Slow: [1], Error: [1] }} />,
    );
    rerender(
      <LoadChart
        datas={{ dates: [1], '5s': [1], '15s': [1], '30s': [1], Slow: [1], Error: [1] }}
      />,
    );

    const ids = mockSetOption.mock.calls.map(([option]) =>
      option.series.map((s: { id: string }) => s.id),
    );
    const slots = ['slot-0', 'slot-1', 'slot-2', 'slot-3', 'slot-4'];
    expect(ids).toEqual([slots, slots]);
  });

  test('should color the series by their keys when colors are given', () => {
    expect(
      seriesColors(
        { dates: [1], Avg: [1], Max: [2] },
        { Avg: colors.green[300], Max: colors.sky[500] },
      ),
    ).toEqual([
      ['Avg', colors.green[300]],
      ['Max', colors.sky[500]],
    ]);
  });
});
