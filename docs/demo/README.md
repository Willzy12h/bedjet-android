# Interactive demo

[Open the demo](https://willzy12h.github.io/bedjet-android/demo/) to try Tonight with a simulated BedJet at 23:30. The clock waits until you advance it or press **Play**. Tap the time in the header or open **Settings → Simulator** for the clock, sample nights, connection tests and command log.

A normal night is saved in this browser when storage is available. Examples run in a separate copy. Choose **My night** or open the clock and tap **Return to my night** to leave an example. The demo uses sample alarms and sleep data. It cannot connect to a BedJet or read alarms, settings or health records from your phone.

| Try it | What to check |
| --- | --- |
| [Rehearse Summer Cool](https://willzy12h.github.io/bedjet-android/demo/?try=tonight) | Tap the fifth bar and slide the fan to 0%. Start the night and move the alarm to 07:30. Open **Details → Rehearse**. Airflow stops at 07:10, Cool resumes at 40% at 07:30 and the BedJet switches off at 07:50. |
| [Five-minute nap](https://willzy12h.github.io/bedjet-android/demo/?nap=5&view=card#tonight) | The sample nap ends at 14:05. The overnight wake stays at 07:00. |
| [Scheduled nap](https://willzy12h.github.io/bedjet-android/demo/?try=schedule) | Choose **Edit steps**, add cooling after wake and schedule it. The Quick nap preset stays the same. |
| [Running Heat step](https://willzy12h.github.io/bedjet-android/demo/?case=heat&detail=open#tonight) | Adjust the active step or a later step. The slider previews as you drag and applies on release. Tap the selected bar to close. |
| [Saved presets](https://willzy12h.github.io/bedjet-android/demo/?presets=example#remote) | Edit the Turbo then cool example, save it and run it from Remote. |
| [Bedside](https://willzy12h.github.io/bedjet-android/demo/?try=bedside) | Rotate the phone. Screen wake requires browser support. If the battery level is unavailable the demo limits it to 15 minutes. |

## Maintenance

GitHub Pages serves `/docs` from `main`. Start `python3 -m http.server --directory docs` from the project root and open <http://localhost:8000/demo/> for a local check.

- The demo is hand-written. Compare changes with the Android screens. In `index.html`, set the build, main commit and UTC date shown by **Help and about**. For a candidate, use its main baseline.
- `demo.js` contains the simulated clock, shared programme calculation, storage, screens, gestures and motion. The simulator section defines samples and incoming links. `demo.css` covers the phone, landscape controls, desktop side panels and motion preferences.
- Change both asset query strings when the code or styles change. Keep assets local, paths relative and device interactions simulated. Check short screens, larger text, reduced motion and the original bookmark links above.
- Figtree and Bricolage Grotesque in `fonts/` use the [SIL Open Font Licence](../licences/). See the [project licence](../../LICENSE) and [third-party notices](../../NOTICE).
