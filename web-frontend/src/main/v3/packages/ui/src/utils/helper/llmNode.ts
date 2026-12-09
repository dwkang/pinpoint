import { GetServerMap } from '@pinpoint-fe/ui/src/constants';

/**
 * A server map LLM node (an LLM endpoint the applications call) has no trace index of its own: its scatter, heatmap
 * and drag read the calls of the llmStat API, which only the NAVER build has (`showLlmStat`).
 * The pages it opens in a new tab (full screen charts, transaction list) carry `nodeCategory=LLM` in the query string.
 */
export const NODE_CATEGORY_QUERY = 'nodeCategory';

/**
 * The node of the LLM calls without a destination (no host), as the collector names it
 * (`LlmCallCompletion.UNKNOWN_DESTINATION`). It keeps the provider's type, like `UNKNOWN_DATABASE`
 * keeps the type of its database, but is drawn with the image of the generic `LLM` type.
 */
export const UNKNOWN_LLM_NODE_NAME = 'UNKNOWN_LLM';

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
