# LESSONS — mDNS

Terse log of non-obvious things learned while building this library, one line
each. IDs are stable (CLAUDE.md, code comments and PRs cite them), so append new
ones and don't renumber. Anything a comment at its point of use already explains
belongs in that comment, not here.

- **D-NNN** — Decisions (load-bearing architecture choices).
- **B-NNN** — Bugs / gotchas (the thing that bit, and the fix).
- **N-NNN** — Notes (build-system / toolchain quirks).

## Decisions

- **D-001** — Releases are changeset-driven (`.changeset/`, `scripts/changeset.py`). `version=` in gradle.properties is the single source of the version, bumped only by the rolling release PR; release.yml publishes when a push to main CHANGES it. A changeset's `change` is the author's call and the source of truth (nothing cross-checks it); while 0.x a `major` bumps the minor, and only a `version:` pin leaves 0.x. A PR needs a changeset only when it touches a file in release scope (`.changeset/config.toml` include/exclude globs); `no-changeset` covers the rest. Stable versions never come from a manual dispatch (pre-releases / retries only), so main, the changelog and Maven Central can't drift.
- **D-002** — The Apple framework / Swift module is `<PascalName>Kit` (`src` → `SrcKit`), derived identically in the convention plugin, `mdns/build.gradle.kts` (KMMBridge) and `scripts/init.sh`. A module named like one of its public types (`MyApp` module + `MyApp` class) makes SKIE rename the type in Swift (`MyApp_`) and lets the bare type shadow the module qualifier in SKIE's generated Swift. Renaming a shipped framework breaks every Swift consumer's `import`.
- **D-003** — Line length is 140, set once as `max_line_length` in the root `.editorconfig`: editors show it, ktlint enforces it and `mise run format` wraps to it. detekt's `MaxLineLength` is off (a second copy of the number could drift). ktlint ignores `max_line_length` in EVERY rule when its `max-line-length` rule is disabled, so that rule stays on. ktlint_official's parameter-count forced-multiline class/function signatures are `unset` (it otherwise wraps a 1-param constructor).
- **D-004** — SKIE Swift bundling is OFF by default. SKIE unpacks the bundled Swift of EVERY linked klib into every framework it builds — no per-dependency opt-out. Bundled Swift that names a type only compiles where that type keeps its plain Swift name, i.e. where the module is `export`ed; elsewhere the link fails ("cannot find type … in scope"). A module that turns bundling on must be `export`ed by every downstream framework.
- **D-005** — Every published jar and the AAR carry `llms.txt` + `llms-full.txt` (the module's public API with KDoc, from Dokka Markdown) under `META-INF/<groupId>/<artifactId>/` — namespaced because a bare `META-INF/llms.txt` from two libraries fails a consumer's Android packaging (duplicate java resource). In the AAR they sit at the archive root, not in classes.jar, so they never reach an APK. Klibs hold no resources; native targets ship them in their sources jars and host-specific `-metadata.jar`s (KGP's `<target>MetadataElements` Jar task). Packed only when the requested tasks include a publish task: the build consumes its own jars (`:mdns-testing`, the samples), and packing always would run Dokka on every check. `mise run llms:check` (CI's Apple leg) verifies the published set.

## Bugs

- **B-001** — AGP stamps a library AAR's `minCompileSdk` with the compileSdk it was BUILT with, and every consumer's `check<Variant>AarMetadata` enforces it — our compileSdk (raised for the Compose sample, N-004) would be forced on all consumers, surfacing only when they assemble. Fixed by `android { aarMetadata { minCompileSdk = <android-min-compile-sdk> } }` in the convention plugin — a separate catalog key, decoupled from compileSdk and minSdk.

## Notes

- **N-001** — Build JDK stays 21: detekt 1.23.8's embedded Kotlin compiler crashes on JDK 25 (detekt/detekt#8714), and it's also the remaining Gradle 10 blocker (`ReportingExtension.file(String)`). Both are fixed in detekt 2.x — revisit when it's stable. Check `build/reports/problems/` after Gradle bumps.
- **N-002** — A git worktree doesn't carry the gitignored `local.properties`; AGP fails at task-graph time ("SDK location not found") — copy it from `local.properties.example`.
- **N-003** — AGP's KMP Android target is a `DecoratedExternalKotlinTarget`, NOT a `KotlinJvmTarget` — `targets.withType<KotlinJvmTarget>()` never reaches it, and unset its `jvmTarget` follows the build JDK. Set `jvmTarget` explicitly on `android { compilerOptions {} }` AND `jvm { compilerOptions {} }` (the convention plugin reads the catalog's `jvm-target`).
- **N-004** — AndroidX AARs carry `minCompileSdk` in their aar-metadata, and AGP's `checkAarMetadata` enforces it: a library bump can force a compileSdk bump. `mise run check` never builds the sample apps — `mise run build:samples` does, and CI's fast leg runs it.
- **N-005** — Kotlin 2.4 idioms pass the whole toolchain (every target with allWarningsAsErrors, ktlint, detekt): explicit backing fields, context parameters, `Uuid.random()` (no opt-in), `when` guards, `$$` strings. An explicit-backing-field `StateFlow` exports as a read-only `StateFlow` (SKIE: `SkieKotlinStateFlow`) — the mutable field is invisible.
- **N-006** — A custom `applyDefaultHierarchyTemplate { … group("apple") { withIos(); withMacos() } }` puts targets DIRECTLY under appleMain — no iosMain/macosMain. The implicit default template has them (native → apple → ios/macos).
- **N-007** — PR templates and YAML issue forms apply only in GitHub's web UI; `gh pr/issue create --body` bypasses them, so agents follow them only because CLAUDE.md §11 says to. A submitted form renders as `### <label>` + answer per field (`_No response_` when skipped). HTML comments don't nest: a template can't quote `<!-- AI: … -->` inside a comment.
- **N-008** — Every `- [ ]` in a PR body is live (one click toggles it) and feeds the "N of M tasks" counter, which a pick-one group can never complete. So checkboxes appear only in the done-gate; choices are plain bullets you prune, and human review is signalled by leaving draft.
- **N-009** — A push or PR made with `GITHUB_TOKEN` triggers no workflows (workflow_dispatch excepted), and creating a PR with it needs "Allow GitHub Actions to create and approve pull requests". release-pr.yml therefore dispatches ci.yml + changeset.yml on `release/next` itself — unless a GitHub App token (`RELEASE_APP_CLIENT_ID`) is configured.
- **N-010** — main is branch-protected, so no workflow pushes to it. The release commit carrying the remote-binary Package.swift lives ONLY on its `vX.Y.Z` tag (a detached commit); main keeps the local-dev Package.swift. SPM resolves the manifest from the tag.
- **N-011** — Dokka 2 still generates Markdown (`gfm-plugin`), but has no Gradle switch for it: register a `DokkaFormatPlugin(formatName = "markdown")` subclass (an `@InternalDokkaGradlePluginApi` opt-in — re-check on Dokka bumps) for `dokkaGenerate*Markdown` (`LlmsTxt.kt`). Applying it in the modules only leaves the root's HTML aggregation working.

## mDNS

- **D-006** — Backends: Apple uses `dns_sd` (mDNSResponder), Android uses `NsdManager`, and only the JVM runs our own RFC 6762 querier. Rule: use the OS mDNS daemon wherever one exists (it shares a system-wide cache and needs no multicast entitlement / lock); our querier exists only because Java has no daemon API and jmDNS sends one burst of three queries per browse, so a device in Wi-Fi power save that misses the burst stays invisible.
- **D-007** — Apple uses `dns_sd`, not `NWBrowser`: `NWBrowser` yields a service *endpoint*, and getting host/port/addresses means opening a connection. `dns_sd`'s Browse → Resolve → GetAddrInfo yields all of them, plus TXT updates while the resolve stays open.
- **D-008** — The registry only ever holds fully resolved services (SRV + TXT + ≥1 address). Every backend feeds the shared `ServiceRegistry`, so Found/Updated/Removed semantics are identical across platforms.
- **B-002** — `dns_sd` reports this host's own services on `lo0` first; resolving on the browse-reported interface yielded only `::1`. Resolve and GetAddrInfo on the client's interface (any, by default) and drop loopback addresses unless they're all there is.
- **N-012** — The JVM querier sends QM (multicast-reply) questions only. Its socket shares 5353 with the OS responder, and a unicast reply to a shared port reaches just one of the sockets. Responses from any source port but 5353 are ignored (RFC 6762 §11).
- **N-013** — Records are named by label list (`DnsName`), never dotted strings: an instance label may itself contain dots (`Paul's Mac.local`). Keys escape `.`/`\` and lowercase (RFC 6763 §4.3).
