import '@testing-library/jest-dom/vitest'
import { cleanup } from '@testing-library/react'
import { afterEach, vi } from 'vitest'

// Testing Library only unmounts between tests on its own when the test runner
// exposes a global afterEach; Vitest doesn't unless `globals` is on.
afterEach(cleanup)

// jsdom has no layout, so it does not implement scrolling.
window.scrollTo = vi.fn() as unknown as typeof window.scrollTo

// No test may reach a real server. The default API address is localhost:8080, often the real backend on a developer's
// machine, and a request still in flight when its test ends (or one made between two tests) would be answered with a
// real 401, which makes the app start a refresh that lands on the next test's stub. Assigned directly, not with
// vi.stubGlobal, so that vi.unstubAllGlobals() in the tests puts this back rather than the real fetch.
globalThis.fetch = () => Promise.reject(new TypeError('network disabled in tests: use mockApi'))
