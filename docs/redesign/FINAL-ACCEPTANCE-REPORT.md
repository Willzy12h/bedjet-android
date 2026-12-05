# Final acceptance report

**Task owner** Codex · **Review date** 5 December 2026  
**Source** [`d6a306c61bc717d7a085fd08c621d21a47aeadf5`](https://github.com/Willzy12h/bedjet-android/commit/d6a306c61bc717d7a085fd08c621d21a47aeadf5) · **Tree** `4deade23ac980b3e5e2f3b7147cc668db9bed118`  
**Branch** `codex/nocturne-permanent-test-acceptance` · **Independent review** [draft PR #37](https://github.com/Willzy12h/bedjet-android/pull/37)  
**Baseline** [November release at `0b0d4cb`](https://github.com/Willzy12h/bedjet-android/commit/0b0d4cbd99483dacc4aa85dd83d0bd7c3bd5811d).

## Scope and commits

| Item | Outcome | Relevant revisions |
| --- | --- | --- |
| SEC-01 | Original private-file overwrite already denied. Enforced explicit external document write authority before opening every export. Kept per-export CSV disclosure across picker recreation. | `2f742f3`, `134f948`, `a2507ad`, `89920de` |
| UX-01 | Confirmed Home hides the configured-unit chooser and Settings still owns selection. | `8bb5907`, verified on the candidate |
| UX-02 | Completed cancellation/ownership handling and persistence checks on the existing reorder gesture. | `8bb5907`, `8698984`, `83ad7ff`, `ccd0ad8` |
| UX-03 | Appearance names and marks the palette actually rendered, including held scheduled changes. Existing palette choices are retained. | `8bb5907`, `2266df3` |
| UX-04 | Removed remaining presentation dependencies on the retired Simple View flag. Old saves and backups retain compatibility. | `8bb5907`, `83ad7ff` |
| UX-05 | Reviewed alarm/notification presentation. No cosmetic change was needed. | November baseline retained |
| UX-06 | Explained read-only sleep data, consent, foreground use and revocation. Android 12/13 remain unsupported by this integration. | `e9491ed`, `2266df3`, `d76f623` |
| UX-07 | Verified direct press-to-edit on the chosen preset with separate normal tap and Edit alternatives. | `8bb5907`, `d7afa87` |
| UX-08 | Kept the visible chevron and reduced-motion transition. Corrected both TalkBack state and action across activity recreation. | `8bb5907`, `d7afa87` |

The full code map, design decisions, migration notes and supervised phone checklist are in [acceptance polish](ACCEPTANCE-POLISH.md). See the [security review](FINAL-SECURITY-REVIEW.md) and [dependency findings](DEPENDENCY-ADVISORIES.md). The public HTML demo was outside this round. The later after-midnight wake investigation is separate and does not modify this APK.

## Verification

The original Build 52's test counts are historical. The table below identifies the new source and its evidence. Test processes do not substitute for signed-byte checks or physical testing.

- The same focused SEC-01 tests against the prior and corrected source produced three expected failing assertions before and 9/9 passing afterwards. These cover denied write access, collection URLs and a user-qualified local authority. The successful case opens a stream through a registered DocumentsProvider. OS grant delivery remains a real-device check.
- A separate Gradle run passed 160 focused Android tests across 11 classes. The workflow helper tests passed 126/126. JUnit counts are kept separate from helper counts and from opted-in capture runs.
- Early candidate runs reported three newly consulted Maven metadata files without existing checksum declarations after the Gradle patch. `8d1a900` added the independently checked upstream hashes. Strict verification stayed enabled.

The visual review of [Build 151](https://github.com/Willzy12h/bedjet-android/actions/runs/47466782172) found broken time and temperature labels at 320dp/200% despite successful capture coverage. Commit `06853be` lets the profile time and usage wrap as whole items and makes Remote mode tiles adapt to available space. Its pointer actions, styling and wake policies are unchanged. Commit `d6a306c` uses the repository's precise text-line bounds check. Both focused native tests passed, including all six Remote modes in Celsius and Fahrenheit. [Before and after at 320dp/200%](narrow-type-review.jpg).

| Build 155 check | Result |
| --- | --- |
| `:core:test` | 388 passed across 53 suites |
| `:app:testDebugUnitTest` | 2,041 passed across 317 suites, zero failures or errors. The ordinary gate skipped 44 opt-in capture cases (16 ScreenshotCapture, 3 P8, 12 large-text, 12 normal and 1 widget). |
| `:app:assembleDebug`, `:app:lintDebug`, `:app:assembleRelease` | Passed. Lint reported zero findings. The release is R8-minified. |
| Opt-in screenshot CI | 15 passed, one gallery-only opt-in case skipped. 212/212 captures decoded and fixture-checked, 28 compared to historical images, 184 without baselines. The comparison reports differences without a pass/fail pixel threshold. |
| Release serialisation | 62 models, 145 fixture cases before and after separate JVM R8 shrinking. The check verified the structure of the actual APK DEX. Executing that DEX on a phone remains part of hardware acceptance. |
| APK manifest and R8 | All 13 requested permissions and all 44 component records, including the 14 exported and their access guards, matched the November public APK. All five checked Guava classes were removed and absent from the R8 map. |
| Verification on a second build host | Exact frozen source passed 388 core and 2,041 Android tests, with the same 44 capture skips. The local debug assembly and lint succeeded. Local release assembly passed on a 2m09s isolated retry after the first R8 daemon stopped while the full test suite was running. |

[Source build and job logs](https://github.com/Willzy12h/bedjet-android/actions/runs/47468069980) · [Gate evidence](https://github.com/Willzy12h/bedjet-android/actions/runs/47468069980/artifacts/15911535892) · [Screenshots and comparisons](https://github.com/Willzy12h/bedjet-android/actions/runs/47468069980/artifacts/15910322383) · [Release and R8 evidence](https://github.com/Willzy12h/bedjet-android/actions/runs/47468069980/artifacts/15910523508) · [Manifest and advisory class comparison](build155-r8-manifest-review.json).

## Permanent TEST APK

| Property | Verified result |
| --- | --- |
| Package | `io.github.willzy12h.nocturne` |
| Version | `1.3.0-beta.1-permanent-test.155` (`20261282`) |
| Android | Minimum 31, target 36. Neither debuggable nor testOnly manifest flag set. |
| APK | `nocturne-20261282-PERMANENT-TEST.apk`, 6,054,062 bytes |
| APK SHA-256 | `f391d1df76965001ab82af9493d07516d42c573b238412de816d02b5fa168f2a` |
| Original permanent TEST certificate SHA-256 | `bd233ddcf84f6ed97a1597d433a0137dd2c0e64b13c2c537bb8ee5508de85f15` |
| Signatures and alignment | A single RSA-4096 signer. v2 and v3 verified with `apksigner verify --min-sdk-version 24`. Standard ZIP and 16 KiB page alignment passed. |
| Packaged payload | All 965 unsigned payload entries matched after signing. Unsigned APK SHA-256 `0bc53035c1853922837a7047290ffd938ed5516ea64cdab19ebb98e6d280875a`. |

The originating workflow passed its prepare, gate, screenshots, release-build and aggregate build jobs. Its separate protected signing job could not sign because its permanent TEST credentials were unavailable. The original TEST key signed the verified CI binary locally. A second GitHub workflow independently fetched the original build evidence and reproduced the package, exact payload, source, certificate, alignment and signature checks. I downloaded the resulting Actions archive and checked its APK against the SHA-256 above. Keys and passwords stayed outside the repository and the verification runner.

[Verified permanent TEST artifact](https://github.com/Willzy12h/bedjet-android/actions/runs/47469986472/artifacts/15910822994) · [Independent verification run](https://github.com/Willzy12h/bedjet-android/actions/runs/47469986472) · [Signed-package receipt](https://github.com/Willzy12h/bedjet-android/blob/59183eb12805d900af7a7214e0d55a45bc451da0/docs/redesign/permanent-test-receipt.json).

The package, signing certificate and greater version code match the October permanent-TEST upgrade path. The November public beta uses a different certificate. The sibling `TEST-ONLY` artifact also uses a different signing identity. The direct verification artifact is retained for 30 days. The reviewed source, public checksums, receipt and build references are retained on this branch.

## Hardware and open decisions

Physical installation over Build 52, retention of existing data, Bluetooth reconnection and detailed hardware behaviour await William’s supervised acceptance. Use the [phone checklist](ACCEPTANCE-POLISH.md) for document providers, profile ordering and gestures, alarm and notification behaviour, Health Connect, widgets, background operation and overnight battery use. Keep physical Off and an independent wake alarm available. A live TalkBack session and a real Android provider grant remain phone checks, as do cloud/work-profile destinations where used.

The three-hour profile-preview boundary can show the following evening to a person starting after midnight. The main Tonight card uses a separate start-now calculation. This candidate retains that scheduling behaviour pending a product decision. The initial recommendation is to align the chooser opened from Tonight with the actual start-now plan and display the wake date and source. No change to the public HTML demo, scheduling rules, production release or default branch is part of this delivery.
