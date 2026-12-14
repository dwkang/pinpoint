import { GetServerMap } from '@pinpoint-fe/ui/src/constants';

/**
 * A server map LLM node (an LLM endpoint the applications call) has no trace index of its own: its scatter, heatmap
 * and drag read its calls from the API that a module keeping them names (`llmNodeApiPath` of the configuration).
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
