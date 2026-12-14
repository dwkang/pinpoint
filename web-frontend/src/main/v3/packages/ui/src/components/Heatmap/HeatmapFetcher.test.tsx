import { fireEvent, render, screen } from '@testing-library/react';
import { expect, test, vi } from 'vitest';
import type { HeatmapChartCoreProps } from './core/HeatmapChartCore';
import { HeatmapFetcher } from './HeatmapFetcher';

const { useGetHeatmapAppData } = vi.hoisted(() => ({
  useGetHeatmapAppData: vi.fn((..._args: unknown[]) => ({ isLoading: false })),
}));
vi.mock('@pinpoint-fe/ui/src/hooks', () => ({
  useServerMapSearchParameters: () => ({
    dateRange: { from: new Date(1000), to: new Date(2000) },
    searchParameters: { from: '1000', to: '2000' },
  }),
  useRequestService: () => 'svc',
  useStoragedSetting: () => [{ yMin: 0, yMax: 200 }, vi.fn()],
  useConfiguration: () => ({ llmNodeApiPath: '/api/llmNode' }),
  useGetHeatmapAppData,
}));
vi.mock('react-i18next', () => ({ useTranslation: () => ({ t: (key: string) => key }) }));
vi.mock('./core/HeatmapChartCore', () => ({
  HeatmapChartCore: ({ onExpand, onDragEnd }: HeatmapChartCoreProps) => (
    <>
      <button onClick={onExpand}>Expand</button>
      <button onClick={() => onDragEnd?.({ x1: 1000, x2: 2000, y1: 200, y2: 0 }, ['success'])}>
        Drag
      </button>
    </>
  ),
}));

test('keeps the selected LLM instance in expanded charts and dragged transaction lists', () => {
  const open = vi.spyOn(window, 'open').mockImplementation(() => null);
  const address = 'api.openai.com:443';
  render(
    <HeatmapFetcher
      nodeData={{ applicationName: 'api.openai.com', serviceType: 'OPENAI' }}
      agentId={address}
      isLlmNode
    />,
  );
  fireEvent.click(screen.getByText('Expand'));
  fireEvent.click(screen.getByText('Drag'));
  const [chart, transactions] = open.mock.calls.map(
    ([url]) => new URL(String(url), 'http://localhost'),
  );
  expect(chart.searchParams.get('agentId')).toBe(address);
  expect(JSON.parse(transactions.searchParams.get('dragInfo')!)).toMatchObject({
    agentId: address,
    dotStatus: ['success'],
  });
  expect(chart.searchParams.get('nodeCategory')).toBe('LLM');
  expect(transactions.searchParams.get('nodeCategory')).toBe('LLM');
  open.mockRestore();
});

// LLM 노드만 configuration의 `llmNodeApiPath`로 조회한다. 다른 노드는 SERVER API다.
test('reads only an LLM node from the API of the configuration', () => {
  render(
    <HeatmapFetcher
      nodeData={{ applicationName: 'api.openai.com', serviceType: 'OPENAI' }}
      isLlmNode
    />,
  );
  expect(useGetHeatmapAppData).toHaveBeenLastCalledWith(
    expect.objectContaining({ applicationName: 'api.openai.com' }),
    undefined,
    '/api/llmNode',
  );

  render(<HeatmapFetcher nodeData={{ applicationName: 'app', serviceType: 'TOMCAT' }} />);
  expect(useGetHeatmapAppData).toHaveBeenLastCalledWith(
    expect.objectContaining({ applicationName: 'app' }),
    undefined,
    undefined,
  );
});
