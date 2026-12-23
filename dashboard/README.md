# Dashboard

React, TypeScript, Vite, Tailwind and TanStack Query. How to run it: [Getting started](../docs/getting-started.md).

| Folder | Content |
|---|---|
| `src/pages` | one file per page |
| `src/api` | every call to the backend and its types |
| `src/components/ui.tsx` | tables, dialogs, fields, buttons |
| `src/components/finops` | parts that know about matches, files and amounts |

- `npm run lint`, `npm run build`, `npm run test:run`
- `npm run test:e2e` clicks through the running system. Set `CHROMIUM_PATH` to use an installed browser.

Amounts are strings from the backend to the screen (`src/lib/currency.ts`); a JavaScript number would round them.
