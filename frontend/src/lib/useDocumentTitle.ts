import { useEffect } from 'react'

const SITE = 'InstaKlon'

/** Puts the page's name in the browser tab (and history, and what screen readers announce on a route change). */
export function useDocumentTitle(title: string | null | undefined) {
  useEffect(() => {
    document.title = title ? `${title} · ${SITE}` : SITE
  }, [title])
}
