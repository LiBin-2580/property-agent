# DCloud compatibility experiment

This is a project-maintained compatibility variant of `@dcloudio/vite-plugin-uni`
5.26. It is not an official DCloud release or a claim of upstream support.

Run `node scripts/prepare-dcloud-compat.mjs` from the repository root to rebuild
the local package. The script downloads the exact official npm archive and
verifies its pinned SHA-512 before extracting it. Only package metadata changes:
the version identifies the local variant, Vite's peer becomes `^7.3.7`, and the
three Vite plugin dependencies use versions that declare Vite 7 support. All
upstream `bin/` and `dist/` files remain unchanged.

The same script builds a separately identified `@jimp/core` compatibility
variant from its pinned official archive. It changes the phin dependency to
3.7.1 and selects that release's official `unpromisified` callback adapter in
both distributed request modules (one line per format). The embedded source
maps' source text is updated to match. No other source file changes; the script
checks the complete member list and a strict changed-file allowlist before packing.

Run `npm run test:build-compat` after a clean install. Its persistent regression
uses only local PNG buffers and a loopback HTTP server, covering image decode,
HTTP success, 404 and dropped connections. Every request must settle within two
seconds; timeout is a failure, including for negative cases.

The root overrides separately select patched Vue, Intlify, esbuild, phin and
other transitive dependencies. These overrides are project-owned compatibility
choices, not DCloud-supported dependency ranges. Fresh installation, dependency
tree validation, both applications' checks and raw audit are required evidence.
