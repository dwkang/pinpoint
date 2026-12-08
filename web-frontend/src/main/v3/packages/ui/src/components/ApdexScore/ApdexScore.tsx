import React from 'react';
import { ApdexScoreFetcher, ApdexScoreFetcherProps, ApdexScoreView } from './ApdexScoreFetcher';
import { ApdexSkeleton, ErrorBoundary } from '..';

export interface ApdexScoreProps extends ApdexScoreFetcherProps {
  /**
   * 서버맵의 LLM 노드다. `/getApdexScore`는 WAS가 아니면 빈 히스토그램이라 0이 나오므로, map이 실어 보낸
   * 노드의 apdex(들어오는 링크의 히스토그램: 5s 이하 만족, 15s 이하 허용)를 그대로 쓴다. agent별 값은 없다.
   */
  isLlmNode?: boolean;
}

export const ApdexScore = ({ isLlmNode, ...props }: ApdexScoreProps) => {
  // 조회 대상이 없으면 fetcher를 아예 마운트하지 않는다. `/getApdexScore`는 applicationName이
  // 필수라 없이 호출하면 400이고, 이 훅은 useSuspenseQuery를 쓸 수 있어 enabled로 막을 수 없다.
  // (nodeData는 상위에서 "선택된 노드 ?? 기준 application"으로 만들어지므로 둘 다 없을 때 비는데,
  //  service를 바꾼 직후처럼 선택도 기준 application도 없는 순간이 실제로 존재한다.)
  if (!props.nodeData?.applicationName || !props.nodeData?.serviceType) {
    return null;
  }

  if (isLlmNode) {
    return props.agentId ? null : <ApdexScoreView apdex={props.nodeData.apdex} />;
  }

  return (
    <ErrorBoundary>
      <React.Suspense fallback={<ApdexSkeleton />}>
        <ApdexScoreFetcher {...props} />
      </React.Suspense>
    </ErrorBoundary>
  );
};
