import { describe, expect, test } from 'vitest';
import { getNodeCategoryQueryString, isLlmNodeCategory } from './llmNode';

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
