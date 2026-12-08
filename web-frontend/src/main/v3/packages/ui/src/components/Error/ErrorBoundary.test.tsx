import { describe, expect, test, vi } from 'vitest';
import { fireEvent, render, screen } from '@testing-library/react';
import { ErrorBoundary } from './ErrorBoundary';
import { ThrowError } from './ThrowError';

vi.mock('react-i18next', () => ({
  useTranslation: () => ({ t: (key: string) => key }),
}));
// `lib` re-exports the chart helpers, and they read a canvas at import time.
vi.mock('@pinpoint-fe/ui/src/lib/charts', () => ({}));
// only what the boundary calls: the hooks index pulls in most of the app
vi.mock('@pinpoint-fe/ui/src/hooks', () => ({
  useSearchParameters: () => ({ search: '' }),
}));

describe('ErrorBoundary', () => {
  test('tells the caller that "Try again" reset it, so the caller can read its data again', () => {
    // React logs what an error boundary catches
    const consoleError = vi.spyOn(console, 'error').mockImplementation(() => {});
    const onReset = vi.fn();

    render(
      <ErrorBoundary onReset={onReset}>
        <ThrowError error={new Error('query failed')} />
      </ErrorBoundary>,
    );
    screen.getByText('query failed');
    fireEvent.click(screen.getByText('COMMON.TRY_AGAIN'));

    expect(onReset).toHaveBeenCalledTimes(1);
    expect(onReset.mock.calls[0][0]).toMatchObject({ reason: 'imperative-api' });
    consoleError.mockRestore();
  });
});
