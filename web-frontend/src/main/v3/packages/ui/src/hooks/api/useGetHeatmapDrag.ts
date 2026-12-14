import { END_POINTS, HeatmapDrag } from '@pinpoint-fe/ui/src/constants';
import { useSuspenseQuery } from '@tanstack/react-query';
import { queryFn } from './reactQueryHelper';
import { convertParamsToQueryString } from '@pinpoint-fe/ui/src/utils';

const getQueryString = (queryParams: Partial<HeatmapDrag.Parameters>) => {
  if (queryParams.application) {
    return '?' + convertParamsToQueryString(queryParams);
  }
  return '';
};

export interface HeatmapDragInfo {
  x1?: number;
  x2?: number;
  y1?: number;
  y2?: number;
  agentId?: string;
  dotStatus?: string[];
}

export interface UseGetHeatmapDragProps {
  application?: { applicationName?: string; serviceType?: string } | null;
  dragInfo?: HeatmapDragInfo | null;
  /** 지정하면 dragInfo.x2 대신 쓴다(목록을 이어서 불러올 때 마지막 시각). */
  x2?: number;
  /**
   * application이 서버맵의 LLM 노드일 때, 그 호출을 읽을 API(configuration의 `llmNodeApiPath`).
   * 그 아래 `/drag`가 `/heatmap/drag`와 같은 파라미터로 답한다.
   */
  llmNodeApiPath?: string;
}

export const useGetHeatmapDrag = ({
  application,
  dragInfo,
  x2,
  llmNodeApiPath,
}: UseGetHeatmapDragProps) => {
  const queryParams = {
    x1: dragInfo?.x1,
    x2: x2 || dragInfo?.x2,
    y1: dragInfo?.y1,
    y2: dragInfo?.y2,
    application: application?.applicationName,
    serviceTypeName: application?.serviceType,
    agentId: dragInfo?.agentId ? dragInfo?.agentId : undefined,
    dotStatus:
      dragInfo?.dotStatus?.length === 1
        ? dragInfo.dotStatus[0] === 'failed'
          ? false
          : true
        : undefined,
  };
  const queryString = getQueryString(queryParams);
  const endpoint = llmNodeApiPath ? `${llmNodeApiPath}/drag` : END_POINTS.HEATMAP_DRAG;

  return useSuspenseQuery<HeatmapDrag.Response | null>({
    queryKey: [endpoint, queryString],
    queryFn: queryString ? queryFn(`${endpoint}${queryString}`) : async () => null,
  });
};
