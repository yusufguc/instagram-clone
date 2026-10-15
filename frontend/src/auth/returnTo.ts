type FromState = { from?: { pathname: string; search?: string; hash?: string } } | null

/** The page a signed-out user was sent away from (ProtectedRoute remembers it), or the feed. */
export function pathToReturnTo(locationState: unknown): string {
  const from = (locationState as FromState)?.from
  return from ? `${from.pathname}${from.search ?? ''}${from.hash ?? ''}` : '/'
}
