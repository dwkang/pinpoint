import { END_POINTS, HeatmapDrag } from '@pinpoint-fe/ui/src/constants';
import { useSuspenseQuery } from '@tanstack/react-query';
import { queryFn } from './reactQueryHelper';
import { convertParamsToQueryString } from '@pinpoint-fe/ui/src/utils';

const getQueryString = (queryParams: Partial<HeatmapDrag.Parameters>, isLlmNode?: boolean) => {
  if (queryParams.application) {
    // an LLM node is the destination of its calls: the llmStat API names it destinationId
    const { application, agentId, ...params } = queryParams;
    return (
      '?' +
      convertParamsToQueryString(
        isLlmNode ? { ...params, destinationId: application, serverAddress: agentId } : queryParams,
      )
    );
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
  /** application이 서버맵의 LLM 노드다. 그 호출을 llmStat API(`LLM_NODE_DRAG`)에서 읽는다. */
  isLlmNode?: boolean;
}

export const useGetHeatmapDrag = ({
  application,
  dragInfo,
  x2,
  isLlmNode,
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
  const queryString = getQueryString(queryParams, isLlmNode);
  const endpoint = isLlmNode ? END_POINTS.LLM_NODE_DRAG : END_POINTS.HEATMAP_DRAG;

  return useSuspenseQuery<HeatmapDrag.Response | null>({
    queryKey: [endpoint, queryString],
    queryFn: queryString ? queryFn(`${endpoint}${queryString}`) : async () => null,
  });
};
