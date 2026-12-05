# Development

Java 21, Minecraft 1.21.1, NeoForge 21.1.236. Base package: `com.radaeli.easyblockpalettes`.

The mod was named Dynamic Block Pallets before its first release, and the dated plans
and validation records in `docs/` keep that name. The `theme` path in
`tools/media-kit/manifests/mod.json` follows the name of the checkout folder.

```powershell
.\gradlew.bat build
.\gradlew.bat runClient
.\gradlew.bat runClient -Pvalidation
.\gradlew.bat runClient -Pvalidation -PgridValidation
.\gradlew.bat runClient -Pvalidation -PgridValidation -Pcorpus
.\gradlew.bat runClient -Pvalidation -Pcorpus
.\gradlew.bat runClient -Pvalidation -PsmallCorpus
```

Normal builds exclude `src/validation` and its fixture blocks. The opt-in client
suite writes results, diagnostics and screenshots under `runs/client/ebp-validation`.
The corpus run uses `runs/corpus/mods`; supply locally installed Create 6.0.10, Chipped 4.0.2, Rechiseled 1.2.6 and their required dependencies. Third-party mod JARs are not redistributed. Never run validation and normal Gradle tasks concurrently in the same checkout.

Run a normal `build` after validation to produce a distributable without fixtures.

## R-UI Lib dependency

All UI primitives belong in `../r-ui-lib`; this mod only composes them. New generic
components and changes to existing components **must be implemented in R-UI Lib**,
including playground examples and validation on both loaders.

The NeoForge 0.12.0 JAR in `libs/` is a separate, pinned dependency, committed so that
CI can build without the sibling checkout. `verifyRUiLib` checks its SHA-256 in local
builds and CI. It is not embedded inside the mod JAR, and players install it from
CurseForge. To move to another version, copy the released JAR into `libs/`, write its
checksum and update the file name in `build.gradle` and the minimum version in
`neoforge.mods.toml`:

```powershell
Copy-Item ../r-ui-lib/neoforge/build/libs/r-ui-lib-neoforge-0.12.0.jar libs/
(Get-FileHash libs/r-ui-lib-neoforge-0.12.0.jar -Algorithm SHA256).Hash.ToLowerInvariant() | Set-Content libs/r-ui-lib-neoforge-0.12.0.jar.sha256
.\gradlew.bat build
```

The library remains MIT licensed; its license is included beside the pinned JAR.
The editor uses the library's Workshop theme (`UiTheme.WORKSHOP`) for its own screen only,
without changing library-wide defaults. Spacing comes from the theme tokens.

## Translations

Every player-facing string lives in `assets/easy_block_palettes/lang/`, in `en_us`
and `pt_br`. `domain` stays free of Minecraft types: generation reports `Issue` codes
that the editor translates. `LanguageFilesTest` checks that both files have the same
keys and placeholders and that the keys used by the editor exist. The in-game
validation suites find controls by their English labels, so run them in `en_us`.
Index exclusion reasons and `/ebp inspect` stay untranslated diagnostics.

## Release

CI and publishing use the shared [mc-ci](https://github.com/radaeli-mc-mods/mc-ci)
workflows, configured in `.github/mod-pipeline.json`. A push to `main` that changes
`mod_version` creates the `v<mod_version>` tag, and the tag publishes to CurseForge
after the `curseforge` environment is approved. Versions containing `beta` are
published as beta files. Release notes come from `CHANGELOG.md`.

## Project page art

`docs/gallery/logo.png` is the mod logo: the README uses it and the build packages it
as `logo.png` at the root of the JAR, where NeoForge reads it for the Mods screen.

The panels in `docs/gallery/media-kit/` are rendered by the shared `../media-kit`
engine from `tools/media-kit/manifests/mod.json`, using in-game screenshots:

```powershell
node ../media-kit/cli.mjs render --manifest tools/media-kit/manifests/mod.json --all
```

## Engine and lifecycle

`domain` contains immutable contracts, weighted OKLab K-Means, harmony planning
(`Harmonies`: HSL-wheel poles, slot distribution, lightness ladders, lock claims and
free-mode drift), priority-aware OKLab matching, lock validation and seeded generation.
It has no Minecraft imports. See [harmony-plan.md](harmony-plan.md).
`QuadSampler` samples two geometric triangles per quad through local sprite UVs,
multiplies vertex/item color, excludes partial alpha and ignores transparent pixels.

`ModelProbe` runs on the Minecraft thread. It resolves the default block item's
effective model and GUI transform, then visits render passes and the quad API used
by the actual item renderer. Identical geometry is deduplicated. Pixel images and
sampled quad regions are reused. Two seeds, neutral/live contexts and two separate
ticks must agree. Overrides, special renderers, animations, unresolved white-sentinel
tints, missing resources and unstable outputs are excluded conservatively.

The two-tick check detects observed instability; it does not prove arbitrary mod
code will never change later. Contextual overrides are therefore excluded even
when their present result looks stable. No placed-world state, MapColor, particle
sprite or mod-specific fallback is substituted for the default item appearance.

Reload listener invocation invalidates the snapshot immediately. Work and query
responses carry a generation; old results are discarded. Extraction waits for model
baking, reload application and overlay teardown. A soft 3 ms tick budget bounds
batch work; a single model can exceed the budget and the maximum is recorded, together with p95/max frame intervals during extraction.
Quantization, matching, fingerprinting and disk persistence run on a dedicated worker.

The fingerprint covers algorithm parameters, game/loader/mod versions, registry IDs,
ordered resource packs and all texture/model/blockstate/atlas resource stack bytes.
Warm starts restore the immutable catalog without quads or native pixel access.
`manifest.json` authenticates the compressed `index.json.gz` with SHA-256. Both are
atomically replaced; partial writes and corruption cause a full rebuild. Sprite
region results are stored in the compressed cache alongside the catalog.

The index, the draft and diagnostics live in `easy_block_palettes/` in the game
directory, outside `config/`, so modpacks do not ship a machine's cache or palette.

`draft.json` is independent of the index. Missing or newly ineligible references
remain visible and block generation until corrected. Cache invalidation does not
erase the user's draft. Invalid draft files fall back to five empty slots.

## Diagnostics

- `/ebp`: open editor.
- `/ebp status`: index generation, state and progress.
- `/ebp inspect "namespace:block"`: profile or exclusion.
- `/ebp rebuild`: force fresh analysis, bypassing the cache.
- `/ebp export`: write catalog, exclusions, timings, memory and query p95 to
  `easy_block_palettes/diagnostics.json` in the game directory.

Client-only mod entry registration prevents loading renderer classes on dedicated
servers. There are no packets or gameplay changes.

See [implementation plan](implementation-plan.md) and [validation record](validation.md)
for the accepted scope and evidence. Performance acceptance requires the measured
pack, hardware and cold/warm conditions; unit tests alone do not establish it.

## Grid editor and type filters

The editor composes `SelectableCard`, `SegmentedControl`, vector lock `IconButton`s,
`Grid` and the existing color controls from R-UI Lib. Cards are neutral;
selection, keyboard focus and block/color preservation have separate indicators.
The side editor becomes a modal below 720 GUI pixels. Cards use a vertical viewport.
The screen is split into title, actions, options, body and status bar regions whose
heights are measured from their content; rows scroll sideways only when they do not
fit. Short feedback uses R-UI toasts; the slot count is a `Stepper`, and disabled
controls explain themselves through their tooltips.

`BlockType` is assigned on the client thread before each entry is published.
Specific vanilla block classes (including mod subclasses) take precedence; other
blocks are full blocks when the default outline shape fills the unit cube and
the collision shape is nonempty, using `EmptyBlockGetter`; otherwise they are `OTHER`.
This excludes plants with a cubic selection box without excluding soul sand or mud. Exceptions fall back to `OTHER` with a
reason in the diagnostic entry. This is structural classification, not an inference
from the item texture, material, full-cube collision solidity, namespace or registry name.
Custom shapes that do not follow vanilla classes may therefore be classified as
full blocks or other instead of a specialized form. Type filters never bypass the
existing visual eligibility checks; a type with zero eligible entries is shown as zero.

`Filters.allowedTypes` intersects with namespaces and ignored IDs everywhere new
candidates are chosen. An empty type set permits nothing. `Filters.all()` explicitly
permits all types; `Filters.initial()` permits only full blocks. Locked anchors outside
the current filters are retained and shown with a warning. They still must exist
and have an eligible visual profile. Individual generation preserves all other slots.

Cache schema 2 and the classifier fingerprint invalidate older indexes once.
Changing filters uses the existing immutable catalog and does not re-extract models.
Older drafts without `allowedTypes` migrate to all types; newly created drafts use
full blocks only. Explicitly empty selections are retained across restarts.

## Creative take-all

The toolbar shows **Take all** only while the local game mode is Creative. Palette
slot *i* goes to hotbar slot *i* as a full stack, overwriting what was there; empty
slots and blocks without an item form are skipped. Like Creative pick-block, it sets
the local inventory and sends `ServerboundSetCreativeModeSlotPacket` through
`MultiPlayerGameMode.handleCreativeModeItemAdd`, so it needs no server-side mod and
the server still rejects it outside Creative.

The grid acceptance runner writes reports and screenshots under
`runs/{client,corpus}/grid-validation`. It includes native input and a queued-worker
barrier to verify that an old alternatives response cannot fill a different slot.
