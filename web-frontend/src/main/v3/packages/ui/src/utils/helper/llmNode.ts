import { GetServerMap } from '@pinpoint-fe/ui/src/constants';

/**
 * A server map LLM node (an LLM endpoint the applications call) has no trace index of its own: its scatter, heatmap
 * and drag read the calls of the llmStat API, which only the NAVER build has (`showLlmStat`).
 * The pages it opens in a new tab (full screen charts, transaction list) carry `nodeCategory=LLM` in the query string.
 */
export const NODE_CATEGORY_QUERY = 'nodeCategory';

export const isLlmNodeCategory = (nodeCategory?: string | null) =>
  nodeCategory === GetServerMap.NodeCategory.LLM;

/** `&nodeCategory=LLM` for the links of an LLM node, '' for the others */
export const getNodeCategoryQueryString = (isLlmNode?: boolean) =>
  isLlmNode ? `&${NODE_CATEGORY_QUERY}=${GetServerMap.NodeCategory.LLM}` : '';

/**
 * Whether the scatter and heatmap of the selected map target are hidden: they are shown for a SERVER node, and for
 * an LLM node when the llmStat API is there. Nothing selected yet (the root application) shows them.
 */
export const shouldHideNodeCharts = (
  target?: { nodeCategory?: string } | null,
  showLlmStat?: boolean,
) => {
  if (!target) {
    return false;
  }
  if (target.nodeCategory === GetServerMap.NodeCategory.SERVER) {
    return false;
  }
  return !(isLlmNodeCategory(target.nodeCategory) && !!showLlmStat);
};
