import '@testing-library/jest-dom/vitest'
import { cleanup } from '@testing-library/react'
import { afterEach, vi } from 'vitest'

// Testing Library only unmounts between tests on its own when the test runner
// exposes a global afterEach; Vitest doesn't unless `globals` is on.
afterEach(cleanup)

// jsdom has no layout, so it does not implement scrolling.
window.scrollTo = vi.fn() as unknown as typeof window.scrollTo
