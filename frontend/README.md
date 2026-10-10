# InstaKlon frontend

React + TypeScript + Vite, styled with Tailwind CSS. Talks to the Spring Boot
API in the repo root.

```
npm install
npm run dev        # http://localhost:5173 (the API allows this origin via CORS)
npm run lint       # oxlint, warnings fail
npm run build      # type-check + production build
npm test           # Vitest + Testing Library
npm run gen:api    # regenerate src/api/schema.d.ts from a running API
```

## API types

`src/api/schema.d.ts` is generated from the API's OpenAPI document and
committed, so builds and CI don't need a running backend. Regenerate it
(with the API up on :8080) whenever an endpoint or DTO changes.

The generator runs through `npx` at a pinned version instead of being a
dependency: it requires TypeScript 5, while this project is on TypeScript 6,
and `npx` gives it its own copy.
