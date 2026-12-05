# Permanent TEST candidate security review

Reviewed on 5 December 2026 against November baseline `0b0d4cbd99483dacc4aa85dd83d0bd7c3bd5811d`. Candidate revisions and executed gates are in [the acceptance report](FINAL-ACCEPTANCE-REPORT.md). Independent reviewers inspected the export changes, the signing diff, and the safety boundaries below. The dependency check used published advisory data. No device-level penetration test or automated whole-repository vulnerability certification is claimed.

## SEC-01 and the document boundary

A picker result crosses from another Android component into code executing with Nocturne's UID. The user can authorise export to a provider of their choice. The risk identified in October was a result causing the writer to use the application's own private storage access. This requires local interaction with document selection. There is no evidence of remote execution.

The October delivery predates [the original corrective commit](https://github.com/Willzy12h/bedjet-android/commit/2f742f3883f35b79cbf15fcc2c4bcd16ba8a0121). November already rejected file URIs, missing authorities, unsupported schemes and the app's own namespace before opening a stream. Review identified a residual gap. An arbitrary external content URI was sufficient even without an individually authorised document write.

The candidate requests an openable document using AndroidX CreateDocument. A cancelled result is ignored. Backup (Settings and Sleep settings), profile share, diagnostics and History CSV all pass through `ExportDestination`. Immediately before a writer opens a truncating stream, the boundary verifies an external content authority, a document or tree-document URI and the explicit write grant to this process. Own-package names, including user-qualified authorities and resolved aliases, are refused. Opaque provider IDs are preserved. No provider brand list, filesystem-path decoding, persistable grant, storage permission or URI logging was introduced. The selection of cloud or work-profile providers remains the user's choice.

The repository keeps its existing read/validation and profile-share lifetime checks. The activity-result handlers retain their cancellation and error paths. Invalid selections present recoverable UI errors. Selecting a location can itself create an empty document in the external picker. The application only opens and truncates its stream after validation. A provider can fail partway through a legitimate write.

The focused tests use benign destinations, a modelled Android grant and a registered DocumentsProvider-backed stream. They distinguish a denied grant from a successful real resolver write and check that rejected inputs never call the opener. Robolectric cannot independently establish the real OS grant lifecycle. Physical Downloads, cloud/work-profile, rotation, back navigation and revocation remain on the phone checklist. See [Android's Storage Access Framework documentation](https://developer.android.com/training/data-storage/shared/documents-files).

## Other boundaries inspected

| Area | Source and conclusion |
| --- | --- |
| Commands and reports | `NightActions.execute` and the owned operation path validate target, expected night, admission, preset and fresh report evidence. Activity recreation and gesture handlers do not acquire command ownership. Off keeps its independent route. The operation/service/UI limits remain 90/100/115 seconds. |
| Bluetooth, widgets and intents | Reviewed manifest export flags, `BedJetService`, system-bound tile, job and presence services, `PlatformClockReceiver` action filtering and shortcut confirmation. The application manifest and release permissions did not change in this branch. Pairing, real reports, lock-screen restrictions and hardware behaviour require a phone. |
| Archive import and recovery | Repository bounds inputs, validates content before changes, revalidates under the writer and takes a recovery snapshot. Imported records do not supply device confirmation. The retired presentation flag can still be decoded from older settings. |
| Health Connect | `HealthConnectAccess` limits the feature to Android 14+ and READ_SLEEP. The candidate changes copy, enabled state and presentation. Sleep content remains separate from diagnostics. |
| Diagnostics | `SupportDiagnostics` uses an explicit field list, local unit aliases and optional precise alarm times. Export errors do not include a dump of the selected document. |
| Build dependencies | [Advisory inventory and dispositions](DEPENDENCY-ADVISORIES.md). Matching build metadata does not establish a reachable production-app defect. The candidate release build runs from a fresh runner without Gradle home or task output caches. |
| Signing | Only a direct push to the named acceptance branch can enter the dedicated `permanent-test` environment. Verification jobs and PRs use their existing isolation. The signer reads an unsigned APK from the checked build, uses tools pinned to the trusted November revision, and checks the signed contents, package, version, v2/v3 certificate and alignment. Public production signing remains separate. The repository owner manages environment protection and credential placement. |

## Residual risks and limits

OS and provider behaviour, physical appliance timing and phone acceptance require external evidence. The selected provider is entrusted with the contents of a valid export and may sync them. The tests exercise application behaviour under controlled inputs. Outstanding advisory triage and any unavailable checks are identified separately in the linked reports. No credentials were read from GitHub or stored in this repository by the review.
