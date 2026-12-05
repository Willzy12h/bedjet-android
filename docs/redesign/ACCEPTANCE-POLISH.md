# Nocturne permanent TEST acceptance review

Codex owns the current acceptance and engineering handover. William approves changes to product behaviour and performs final hardware acceptance. Previous authors and reviews remain attributed in Git history.

This branch targets phones running the October permanent TEST installation. It retains the November application, including weekly scheduling, the Remote tab and read-only Health Connect. It does not publish a public release. Installation identity and results belong in [the acceptance report](FINAL-ACCEPTANCE-REPORT.md).

## Baseline

The December review fetched all remote branches. The October application revision `3fd7f043` precedes delivery `43ea8bd6` by five commits, with no changes in app or core. The November release `0b0d4cbd99483dacc4aa85dd83d0bd7c3bd5811d` contains that delivery and 200 subsequent commits. Other live heads include the older beta branch, the generated gallery and unmerged dependency proposals. The original delivery branch is no longer advertised. Historical documents remain available in [the October tree](https://github.com/Willzy12h/bedjet-android/tree/43ea8bd668d13bbb325b99f122ddeb4091300315/docs). The acceptance branch starts at the November release.

## Issue-to-code map

| Item | Current implementation and decision | Verification targets |
| --- | --- | --- |
| SEC-01 | `ExportDestination` protects every export stream. `CreateExportDocument` requests an openable document. Backup, profile, diagnostics and CSV keep their existing encoders, owners and cancellation rules. | `ExportDestinationTest`, `ProfileFileFlowTest`, `ProfileShareRequestTest`, `RepositoryTest`, `DiagnosticsDisclosureTest`, `DemoSessionIsolationTest`. See [security review](FINAL-SECURITY-REVIEW.md). |
| UX-01 | Already implemented in the setup card. A selected unit hides the Home chooser. Clearing it restores setup. Settings retains selection and reconnecting keeps the selected unit. | `HomeBedJetPickerTest` exercises selection, removal, multiple remembered units, Settings and Demo exit. |
| UX-02 | Keep the existing keyed, variable-height Profiles list, lifted card, edge scroll and accessible move actions. Cancel discards the draft. A completed drop saves the profile IDs through the existing repository. | `ProfileListDragTest` for the pointer path. `RepositoryTest` for order and weekly schedule after a fresh repository instance. |
| UX-03 | The mode chooses one of two saved palettes. A user can put a darker palette in the light slot. The picker also explains a scheduled change held for brightness consent and identifies the palette actually on screen. | `FinalThemeAcceptanceTest`, appearance and palette tests, Settings, navigation, dialogs and widget evidence. |
| UX-04 | Standard view was already the only selectable layout. The remaining Remote indicator now follows fresh device evidence and motion settings for either saved value. The obsolete presentation flag is omitted from import preview. Old backups can still be decoded. | `FinalRemoteLayoutTest`, `ImportSectionsTest`, stored-data compatibility and release serialisation. |
| UX-05 | The existing notification and alarm presentation and behaviour are retained. | Existing alarm, notification, widget and lock-screen coverage. Real delivery is a phone check. |
| UX-06 | PR #18 removed writing to Health Connect. Settings and the permission rationale describe foreground reads of other apps’ sleep records for Tonight and Sleep, Android 14+, independent consent, revocation and how Nocturne uses the data. Neither BedJet session duration nor the programme measures sleep quality. | `HealthReadDemoBoundaryTest`, `FeatureUiTest`, `HealthDemoIsolationTest` and manifest permission audit. |
| UX-07 | Normal tap uses the current command guard. Long-press opens the chosen preset editor through Compose combinedClickable. Edit remains available. Off has no editable preset. | A pointer hold on Heat in `TonightLayoutTest`, ordinary tap coverage and Boost editor captures. |
| UX-08 | Keep the full-width disclosure, chevron and reduced-motion transition. TalkBack now receives the current expanded/collapsed state and the corresponding click action. The Start control remains separate. | `TonightLayoutTest` checks semantics before and after recreation and collapse. Check TalkBack and 200% type on the phone. |

## Decisions retained

The historical security change is [2f742f3](https://github.com/Willzy12h/bedjet-android/commit/2f742f3883f35b79cbf15fcc2c4bcd16ba8a0121), the initial interaction changes are [8bb5907](https://github.com/Willzy12h/bedjet-android/commit/8bb590771da7b652bafe0d5d4132ca8897ce9571) and the subsequent read-only decision is [PR #18](https://github.com/Willzy12h/bedjet-android/pull/18). Restoring the former health-writing permission, allocating new profile IDs, rewriting saved palettes or changing the BLE owner would undo independently accepted behaviour. No storage migration or additional Android permission is required by these refinements.

## Phone acceptance

All items below require a person with the target phone. Record the APK hash, installed version, Android/One UI and BedJet firmware. Keep the physical Off control within reach for daytime tests and an independent wake alarm for overnight use.

1. Install the **verified permanent TEST** APK as an update over the October installation. Opening Nocturne must preserve profiles, history, presets, selected unit, appearance and original slots. Stop if Android asks to remove the installed app.
2. Confirm the selected name and connection status on Home, change the unit in Settings and forget it. Check that setup returns without selecting a different unit. Disconnect and reconnect, and exercise Demo isolation.
3. With supervision, try Heat, Cool, Turbo, a small fan adjustment and Off. Compare each reported result with the appliance. Use Off with no programme selected.
4. Expand and collapse the night bar without starting anything. Start a short programme explicitly. Check the reported first step and the distinct pending, confirmed and unknown states. Try physical Off and reconnection. Preserve the original slot.
5. Drag profiles of different heights up and down. Cancel a drag and repeat with TalkBack move actions. Verify the order and weekly assignments after rotation, navigation and relaunch.
6. Tap a preset, return to standby, then hold the same preset. Edit or cancel. Confirm that the hold, an interrupted gesture and repeated presses do not issue a command. Check Edit and Back.
7. Compare Midnight Ink and Overcast in both saved slots, including a held scheduled change. Inspect tabs, dialogs, widgets, 320dp width, large display size, 200% fonts and disabled system animations.
8. On Android 14+, check the Health Connect explanation, grant read access, return to Tonight/Sleep and revoke access in Android. On Android 12/13 confirm the unsupported state. Verify the BedJet still operates independently.
9. Export a backup, a single profile, diagnostics and CSV through the system picker. Try a local and, if available, cloud/work-profile provider. Cancel and retry, including rotating while the picker is open.
10. Exercise notifications, alarms, widget actions and the Quick Settings tile on the intended unit. Check background and screen-off operation, reconnection, report freshness and battery use.
11. After supervised checks, observe an overnight programme and wake, keep the independent alarm and compare the restored original slot. Record any unexpected appliance action and stop the test.
