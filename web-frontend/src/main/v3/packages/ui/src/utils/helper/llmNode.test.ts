import { describe, expect, test } from 'vitest';
import { GetServerMap } from '@pinpoint-fe/ui/src/constants';
import { getNodeCategoryQueryString, isLlmNodeCategory, shouldHideNodeCharts } from './llmNode';

const { SERVER, LLM, DATABASE } = GetServerMap.NodeCategory;

describe('shouldHideNodeCharts', () => {
  test('should show the charts of a server node', () => {
    expect(shouldHideNodeCharts({ nodeCategory: SERVER })).toBe(false);
    expect(shouldHideNodeCharts({ nodeCategory: SERVER }, false)).toBe(false);
  });

  test('should show the charts of an LLM node only when the llmStat API is there', () => {
    expect(shouldHideNodeCharts({ nodeCategory: LLM }, true)).toBe(false);
    // the open source build has no llmStat API
    expect(shouldHideNodeCharts({ nodeCategory: LLM }, false)).toBe(true);
    expect(shouldHideNodeCharts({ nodeCategory: LLM })).toBe(true);
  });

  test('should hide the charts of the other nodes and of a link', () => {
    expect(shouldHideNodeCharts({ nodeCategory: DATABASE }, true)).toBe(true);
    // a link has no category
    expect(shouldHideNodeCharts({}, true)).toBe(true);
  });

  test('should show the charts when nothing is selected', () => {
    expect(shouldHideNodeCharts(undefined)).toBe(false);
    expect(shouldHideNodeCharts(null, true)).toBe(false);
  });
});

describe('the query string of the pages an LLM node opens', () => {
  test('should mark the pages of an LLM node only', () => {
    expect(getNodeCategoryQueryString(true)).toBe('&nodeCategory=LLM');
    expect(getNodeCategoryQueryString(false)).toBe('');
    expect(getNodeCategoryQueryString()).toBe('');
  });

  test('should read the mark back', () => {
    const params = new URLSearchParams(`?from=1${getNodeCategoryQueryString(true)}`);
    expect(isLlmNodeCategory(params.get('nodeCategory'))).toBe(true);
    expect(isLlmNodeCategory(new URLSearchParams('?from=1').get('nodeCategory'))).toBe(false);
  });
});
